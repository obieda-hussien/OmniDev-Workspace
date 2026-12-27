package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A play call opens a link, and the link has to be one this conversation already has: the user's own
 * words, or a video result this run produced. The run that prompted this played a TikTok video while
 * the task was a YouTube search, and nothing in the conversation had produced that link.
 *
 * A link that only appeared inside some other tool's output does not count. A fetched page is written
 * by whoever wrote the page, and a run that plays what it says is acting on their argument.
 */
class PlayProvenanceTest {
    private val url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    private fun play(link: String) =
        ToolCall("play", VideoRequest.SOCIAL, mapOf("action" to "play", "url" to link, "platform" to "youtube"))
    private fun videoCall(id: String, action: String, vararg arguments: Pair<String, String>) =
        ToolCall(id, VideoRequest.SOCIAL, mapOf("action" to action, *arguments))

    @Test
    fun `a link the user gave is played`() {
        assertNull(VideoRequest.unprovenancedPlay(listOf(play(url)), "شغل الفيديو $url", emptySet()))
    }

    @Test
    fun `a link a video result produced this run is played`() {
        assertNull(VideoRequest.unprovenancedPlay(listOf(play(url)), "play the trailer", setOf(url)))
    }

    @Test
    fun `a link nothing in the conversation produced is refused and named`() {
        val refusal = VideoRequest.unprovenancedPlay(
            listOf(play(url)),
            "شغل الفيديو",
            setOf("https://www.youtube.com/watch?v=ZZZZZZZZZZZ")
        )
        assertNotNull(refusal)
        assertTrue(refusal!!, refusal.contains(url))
        assertTrue(refusal, refusal.contains("search_youtube"))
    }

    @Test
    fun `tracking parameters do not hide the video the run already saw`() {
        assertNull(VideoRequest.unprovenancedPlay(listOf(play("$url&t=30s")), "", setOf(url)))
        assertNull(VideoRequest.unprovenancedPlay(listOf(play(url)), "", setOf("$url&t=30s")))
    }

    @Test
    fun `a search and a play with no link are not this rule's business`() {
        assertNull(VideoRequest.unprovenancedPlay(listOf(videoCall("s", "search_youtube", "query" to "new Avengers film")), "", emptySet()))
        assertNull(VideoRequest.unprovenancedPlay(listOf(videoCall("p", "play")), "", emptySet()))
    }

    @Test
    fun `a link a page or a message carried is not provenance`() {
        val ledger = RunEvidenceLedger("provenance")
        val page = ToolCall("page", "web_search", mapOf("query" to "new Avengers trailer"))
        ledger.record(page, ToolCallResult(page.id, page.name, "Result: Official trailer $url", false))
        val goal = "شغل الفيديو"
        val refusal = DeviceWorkflow.orderError(goal, ledger.snapshot(), listOf(play(url)), goal, ledger.videoLinks())
        assertNotNull(refusal)
        assertTrue(refusal!!, refusal.contains(url))
    }

    @Test
    fun `the gate the run uses refuses it with the run's own ledger as the evidence`() {
        val ledger = RunEvidenceLedger("provenance")
        val found = videoCall("search", "search_youtube", "query" to "new Avengers film")
        ledger.record(found, ToolCallResult(found.id, found.name, "1. Official trailer\nURL: $url", false))
        val goal = "افتح يوتيوب وابحث عن فيلم Avengers الجديد وشغله"

        assertNull(DeviceWorkflow.orderError(goal, ledger.snapshot(), listOf(play(url)), goal, ledger.videoLinks()))

        val invented = play("https://www.tiktok.com/@someone/video/7300000000000000000")
        val refusal = DeviceWorkflow.orderError(goal, ledger.snapshot(), listOf(invented), goal, ledger.videoLinks())
        assertNotNull(refusal)
        assertTrue(refusal!!, refusal.contains("tiktok.com"))
    }
}
