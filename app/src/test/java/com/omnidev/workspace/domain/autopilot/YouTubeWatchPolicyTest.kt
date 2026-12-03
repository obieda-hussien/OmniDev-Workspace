package com.omnidev.workspace.domain.autopilot
import org.junit.Assert.assertEquals
import org.junit.Test

class YouTubeWatchPolicyTest {
    private val channel = "UC" + "a".repeat(22)
    private val first = YouTubeUpload(channel, "a".repeat(11), 1_001, "First")
    @Test fun sourceIsOneExactChannel() {
        assertEquals(channel, YouTubeWatchPolicy.channelId("https://www.youtube.com/channel/$channel"))
        assertEquals(channel, YouTubeWatchPolicy.channelId(channel))
        assertEquals(null, YouTubeWatchPolicy.channelId("https://www.youtube.com.evil.test/channel/$channel"))
        assertEquals(null, YouTubeWatchPolicy.channelId("https://www.youtube.com/@unresolved"))
    }
    @Test fun detectsNewUploadNotEditsForeignChannelsOrBackfill() {
        assertEquals(first, YouTubeWatchPolicy.latest(channel, 1_000, 1_200, null, listOf(
            first.copy(publishedMs = 900), first.copy(channel = "UC" + "b".repeat(22), publishedMs = 1_150),
            first.copy(video = "bad", publishedMs = 1_150), first, first.copy(publishedMs = 1_300))))
        assertEquals(null, YouTubeWatchPolicy.latest(channel, 1_000, 1_200, first, listOf(first.copy(title = "Edited"))))
        val next = first.copy(video = "b".repeat(11), publishedMs = 1_002)
        assertEquals(next, YouTubeWatchPolicy.latest(channel, 1_000, 1_200, first, listOf(first, next)))
    }
}
