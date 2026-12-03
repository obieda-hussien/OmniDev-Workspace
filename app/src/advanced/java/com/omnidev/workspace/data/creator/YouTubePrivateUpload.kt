package com.omnidev.workspace.data.creator

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** Internal only. The caller must bind a single-use, owner-approved immutable local file and fresh grant. */
internal class YouTubePrivateUpload(private val transport: Transport) {
    data class Draft(
        val channelId: String,
        val title: String,
        val description: String,
        val categoryId: String,
        val madeForKids: Boolean
    )

    data class Reply(val code: Int, val range: String?, val body: String?)
    data class Receipt(val videoId: String, val channelId: String)

    private val used = AtomicBoolean(false)

    /** Implementations must use the same authenticated authorization context for every request. */
    interface Transport {
        fun channelMatches(channelId: String): Boolean
        fun start(metadata: JSONObject, mime: String, contentLength: Long): String
        fun put(url: HttpUrl, mime: String, range: String, buffer: ByteArray, count: Int): Reply
        fun status(url: HttpUrl, contentLength: Long): Reply
    }

    /**
     * Streams from a previously reviewed immutable snapshot, positioned at the provided byte offset.
     * The entire method is blocking and must run off the UI thread. Never automatically call it
     * twice after ambiguous outcomes. The internal recovery is scoped to this single session URL.
     */
    fun run(
        draft: Draft, mime: String, length: Long, openSnapshotAt: (Long) -> InputStream,
        checkGrantAndCancellation: () -> Unit
    ): Receipt {
        val metadata = metadata(draft)
        require(mimePattern.matches(mime) && length in 1..MAX_BYTES) { "Unsupported video MIME type or size." }
        checkGrantAndCancellation()
        check(transport.channelMatches(draft.channelId)) { "YouTube did not identify exactly the selected channel." }
        checkGrantAndCancellation()
        check(used.compareAndSet(false, true)) { "This upload approval has already been used." }
        val session = sessionUrl(transport.start(metadata, mime, length))
        val buffer = ByteArray(CHUNK)
        var offset = 0L
        var recovery = 0
        var partialReplies = 0
        try {
            while (offset < length) {
                val count = minOf(CHUNK.toLong(), length - offset).toInt()
                val submittedUntil = offset + count
                checkGrantAndCancellation()
                openSnapshotAt(offset).use { stream ->
                    var read = 0
                    while (read < count) {
                        checkGrantAndCancellation()
                        val n = stream.read(buffer, read, count - read)
                        if (n <= 0) throw IOException("The selected video changed or could not be read.")
                        read += n
                    }
                    if (submittedUntil == length && stream.read() != -1) {
                        throw IOException("The selected video does not match its approved size.")
                    }
                }
                checkGrantAndCancellation()
                val range = "bytes $offset-${submittedUntil - 1}/$length"
                val sent = try {
                    transport.put(session, mime, range, buffer, count)
                } catch (_: IOException) {
                    null
                }
                val reply = if (sent == null || sent.code == 429 || sent.code in 500..599) {
                    if (++recovery > 2) throw unverified()
                    checkGrantAndCancellation()
                    transport.status(session, length)
                } else sent
                checkGrantAndCancellation()
                if (reply.code in 200..299) {
                    if (submittedUntil != length) throw unverified()
                    return verifyReceipt(draft.channelId, reply.body)
                }
                if (reply.code != 308) throw unverified()
                val next = acknowledged(reply.range)
                if (next !in offset..submittedUntil) throw unverified()
                if (next < submittedUntil && ++partialReplies > 4) throw unverified()
                if (next == length) {
                    // The transfer is not confirmed just because it acknowledged all bytes.
                    checkGrantAndCancellation()
                    val final = transport.status(session, length)
                    checkGrantAndCancellation()
                    if (final.code !in 200..299) throw unverified()
                    return verifyReceipt(draft.channelId, final.body)
                }
                offset = next
            }
        } finally {
            buffer.fill(0)
        }
        throw unverified()
    }

    private fun acknowledged(header: String?): Long {
        if (header == null) return 0L
        val last = rangePattern.matchEntire(header)?.groupValues?.get(1)?.toLongOrNull() ?: throw unverified()
        if (last >= MAX_BYTES) throw unverified()
        return last + 1
    }

    private fun verifyReceipt(expected: String, body: String?): Receipt {
        val resource = body?.takeIf { it.length <= MAX_REPLY_BYTES }?.let {
            try { JSONObject(it) } catch (_: org.json.JSONException) { throw unverified() }
        } ?: throw unverified()
        val id = resource.optString("id")
        check(videoId.matches(id) && resource.optJSONObject("snippet")?.optString("channelId") == expected &&
            resource.optJSONObject("status")?.optString("privacyStatus") == "private") {
            "YouTube did not verify the approved channel and private visibility. Check YouTube Studio before retrying."
        }
        return Receipt(id, expected)
    }

    private fun metadata(draft: Draft): JSONObject {
        require(channelId.matches(draft.channelId)) { "Choose a valid YouTube channel." }
        require(draft.title.length in 1..200 && draft.title.isNotBlank() && draft.title.codePointCount(0, draft.title.length) <= 100 &&
            draft.title.none { it == '<' || it == '>' || it.isISOControl() }) { "Invalid video title." }
        require(draft.description.length <= 5000 && draft.description.toByteArray(Charsets.UTF_8).size <= 5000 &&
            draft.description.none { it == '<' || it == '>' || (it.isISOControl() && it !in "\r\n\t") }) {
            "Invalid video description."
        }
        require(Regex("[1-9][0-9]{0,3}").matches(draft.categoryId)) { "Choose a valid video category." }
        return JSONObject().put("snippet", JSONObject().put("title", draft.title)
            .put("description", draft.description).put("categoryId", draft.categoryId))
            .put("status", JSONObject().put("privacyStatus", "private")
                .put("selfDeclaredMadeForKids", draft.madeForKids))
    }

    companion object {
        private const val MAX_BYTES = 512L * 1024 * 1024
        private const val CHUNK = 256 * 1024
        internal const val MAX_REPLY_BYTES = 65_536
        internal const val UPLOAD_PATH = "/upload/youtube/v3/videos"
        private val rangePattern = Regex("bytes=0-([0-9]{1,12})")
        private val channelId = Regex("UC[A-Za-z0-9_-]{22}")
        private val videoId = Regex("[A-Za-z0-9_-]{11}")
        private val mimePattern = Regex("video/[a-zA-Z0-9][a-zA-Z0-9.+-]{0,62}")

        fun sessionUrl(value: String): HttpUrl {
            val url = value.takeIf { it.length <= 4096 && it == it.trim() }?.toHttpUrlOrNull()
            check(url != null && url.isHttps && url.port == 443 &&
                url.host in setOf("www.googleapis.com", "youtube.googleapis.com") &&
                url.encodedUsername.isEmpty() && url.encodedPassword.isEmpty() && url.fragment == null &&
                url.encodedPath == UPLOAD_PATH &&
                url.queryParameterValues("upload_id").singleOrNull()?.let {
                    it.isNotEmpty() && it.all { ch -> ch.code in 33..126 }
                } == true) { "YouTube did not return a trusted upload location." }
            return url
        }

        private fun unverified(): IOException =
            IOException("YouTube upload was not confirmed. Check YouTube Studio before retrying.")
    }
}
