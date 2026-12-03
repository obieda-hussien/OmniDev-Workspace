package com.omnidev.workspace.data.creator

import okhttp3.HttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class YouTubePrivateUploadTest {
    private val channel = "UCabcdefghijklmnopqrstuv"
    private val video = "abcde01234_"
    private val base = "https://www.googleapis.com/upload/youtube/v3/videos?upload_id=test"
    private val request = YouTubePrivateUpload.Draft(channel, "Test title", "Test description", "22", false)
    private fun completed(
        owner: String = channel,
        visibility: String = "private"
    ) = YouTubePrivateUpload.Reply(201, null, JSONObject()
        .put("id", video)
        .put("snippet", JSONObject().put("channelId", owner))
        .put("status", JSONObject().put("privacyStatus", visibility)).toString())

    @Test fun explicitlyPrivateAndNoMediaSentToUntrustedLocation() {
        val fake = Fake("https://www.googleapis.com.evil.test/upload/youtube/v3/videos?upload_id=test")
        fails<IllegalStateException> { upload(fake, byteArrayOf(1)) }
        assertTrue(fake.sent.isEmpty())
        assertEquals("private", fake.metadata!!.getJSONObject("status").getString("privacyStatus"))
        assertFalse(fake.metadata!!.getJSONObject("status").has("publishAt"))
    }

    @Test fun streamingBoundsAndRecoveryUseTheSameSession() {
        val size = 262_144
        val opens = mutableListOf<Long>()
        val bytes = ByteArray(size * 2 + 31)
        val fake = Fake(base).apply {
            chunks.add(YouTubePrivateUpload.Reply(308, "bytes=0-${size - 1}", null))
            chunks.add(IOException("ambiguous"))
            queries.add(YouTubePrivateUpload.Reply(308, "bytes=0-${size * 2 - 1}", null))
            chunks.add(completed())
        }
        assertEquals(video, upload(fake, bytes, opens).videoId)
        assertEquals(listOf(0L, size.toLong(), size.toLong() * 2), opens)
        assertEquals(listOf(size, size, 31), fake.sent.map { it.second })
        assertEquals(1, fake.starts)
        assertEquals(1, fake.statusReads)
        assertTrue(fake.sent.all { it.first.toString() == base })
    }

    @Test fun unknownTerminalResultNeverStartsAnotherSession() {
        val fake = Fake(base).apply {
            chunks.add(IOException("missing terminal reply"))
            queries.add(YouTubePrivateUpload.Reply(404, null, null))
        }
        fails<IOException> { upload(fake, byteArrayOf(1)) }
        assertEquals(1, fake.starts)
        assertEquals(1, fake.statusReads)
    }

    @Test fun refusesWrongVideoVisibilityChannelAndInvalidStorageLength() {
        for (reply in listOf(completed(visibility = "public"), completed(owner = "UC0000000000000000000000"))) {
            val fake = Fake(base).apply { chunks.add(reply) }
            fails<IllegalStateException> { upload(fake, byteArrayOf(1)) }
        }
        val fake = Fake(base)
        fails<IOException> { uploader(fake).run(request, "video/mp4", 1, { ByteArrayInputStream(byteArrayOf(1, 2)) }) {} }
        assertTrue(fake.sent.isEmpty())
    }

    @Test fun grantRevocationStopsBeforeAnyChunk() {
        val fake = Fake(base)
        var permissions = 0
        fails<SecurityException> {
            uploader(fake).run(request, "video/mp4", 1, { ByteArrayInputStream(byteArrayOf(1)) }) {
                if (++permissions == 3) throw SecurityException("revoked")
            }
        }
        assertEquals(1, fake.starts)
        assertTrue(fake.sent.isEmpty())
        assertEquals(0, fake.statusReads)
    }

    @Test fun refusesServerRangeBeyondSubmittedBytes() {
        val fake = Fake(base).apply { chunks.add(YouTubePrivateUpload.Reply(308, "bytes=0-400000", null)) }
        fails<IOException> { upload(fake, ByteArray(262_145)) }
        assertEquals(1, fake.sent.size)
    }

    @Test fun rejectsAmbiguousChannelBeforeSessionCreation() {
        val fake = Fake(base).apply { selectedChannelMatches = false }
        fails<IllegalStateException> { upload(fake, byteArrayOf(1)) }
        assertEquals(0, fake.starts)
    }

    @Test fun terminalReceiptAfterLostPutUsesOriginalSession() {
        val fake = Fake(base).apply {
            chunks.add(IOException("missing terminal reply"))
            queries.add(completed())
        }
        assertEquals(video, upload(fake, byteArrayOf(1)).videoId)
        assertEquals(1, fake.starts)
        assertEquals(1, fake.statusReads)
    }

    @Test fun failedAttemptCannotReuseTheSameUploadEngine() {
        val fake = Fake(base).apply {
            chunks.add(IOException("missing terminal reply"))
            queries.add(YouTubePrivateUpload.Reply(404, null, null))
        }
        val engine = uploader(fake)
        fails<IOException> {
            engine.run(request, "video/mp4", 1, { ByteArrayInputStream(byteArrayOf(1)) }) {}
        }
        fails<IllegalStateException> {
            engine.run(request, "video/mp4", 1, { ByteArrayInputStream(byteArrayOf(1)) }) {}
        }
        assertEquals(1, fake.starts)
    }

    private fun upload(fake: Fake, bytes: ByteArray, opens: MutableList<Long> = mutableListOf()) =
        uploader(fake).run(request, "video/mp4", bytes.size.toLong(), { offset ->
            opens += offset
            ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt())
        }) {}

    private fun uploader(fake: Fake) = YouTubePrivateUpload(fake)
    private inline fun <reified T : Throwable> fails(block: () -> Unit) {
        try { block(); fail("Expected ${T::class.java.simpleName}") } catch (actual: Throwable) {
            if (actual !is T) throw actual
        }
    }

    private class Fake(private val location: String) : YouTubePrivateUpload.Transport {
        var starts = 0
        var statusReads = 0
        var metadata: JSONObject? = null
        val sent = mutableListOf<Pair<HttpUrl, Int>>()
        val chunks = ArrayDeque<Any>()
        val queries = ArrayDeque<YouTubePrivateUpload.Reply>()
        var selectedChannelMatches = true
        override fun channelMatches(channelId: String): Boolean = selectedChannelMatches
        override fun start(metadata: JSONObject, mime: String, contentLength: Long): String {
            starts++
            this.metadata = metadata
            return location
        }
        override fun put(url: HttpUrl, mime: String, range: String, buffer: ByteArray, count: Int): YouTubePrivateUpload.Reply {
            sent += url to count
            val answer = chunks.removeFirst()
            if (answer is IOException) throw answer
            return answer as YouTubePrivateUpload.Reply
        }
        override fun status(url: HttpUrl, contentLength: Long): YouTubePrivateUpload.Reply {
            assertEquals(location, url.toString())
            statusReads++
            return queries.removeFirst()
        }
    }
}
