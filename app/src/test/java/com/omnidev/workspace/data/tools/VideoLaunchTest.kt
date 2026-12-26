package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tool that could not open anything must not answer with the sentence for a handoff.
 *
 * The case that started this: `play` answered "Opening YouTube video in the appropriate app…"
 * before a handler had been resolved, so a run that opened nothing carried a line that reads like
 * an accomplishment. These cases pin the answer to the two facts the device supplies.
 */
class VideoLaunchTest {

    private val youtube = VideoLaunch.Handler(packageName = "com.google.android.youtube", label = "YouTube")

    @Test fun `a handed off link names the app and does not promise playback`() {
        val outcome = VideoLaunch.decide("YouTube", youtube, startError = null)
        val message = VideoLaunch.message("YouTube", outcome)

        assertFalse(VideoLaunch.isError(outcome))
        assertTrue(message, message.contains("YouTube"))
        assertFalse("the message must not claim the video is opening", message.contains("Opening"))
        assertFalse("the message must not claim playback", message.contains("playing"))
    }

    @Test fun `a device with no handler says nothing was opened and is an error`() {
        val outcome = VideoLaunch.decide("YouTube", handler = null, startError = null)
        val message = VideoLaunch.message("YouTube", outcome)

        assertEquals(VideoLaunch.Outcome.NoHandler, outcome)
        assertTrue(VideoLaunch.isError(outcome))
        assertTrue(message, message.contains("no video was opened"))
        assertFalse(message.contains("Opening"))
    }

    @Test fun `a start failure keeps the reason instead of reporting a handoff`() {
        val outcome = VideoLaunch.decide("TikTok", youtube, startError = "Permission Denial: not exported")
        val message = VideoLaunch.message("TikTok", outcome)

        assertTrue(VideoLaunch.isError(outcome))
        assertTrue(message, message.contains("Permission Denial: not exported"))
        assertFalse(message.contains("Sent the TikTok link"))
    }

    @Test fun `a call that names one platform and passes another is refused before the device is touched`() {
        val refused = VideoLaunch.mismatch("youtube", "TikTok")
        assertTrue(refused != null)
        val message = VideoLaunch.message("TikTok", refused!!)

        assertTrue(VideoLaunch.isError(refused))
        assertTrue(message, message.contains("youtube") && message.contains("TikTok"))
        assertTrue(message, message.contains("nothing was opened"))
        assertFalse(message.contains("Sent the"))
    }

    @Test fun `naming the right platform is not a refusal, in any of its spellings`() {
        assertTrue(VideoLaunch.mismatch(null, "YouTube") == null)
        assertTrue(VideoLaunch.mismatch("  ", "YouTube") == null)
        assertTrue(VideoLaunch.mismatch("YouTube", "YouTube") == null)
        assertTrue(VideoLaunch.mismatch("youtube", "YouTube") == null)
        assertTrue(VideoLaunch.mismatch("x", "Twitter/X") == null)
        assertTrue(VideoLaunch.mismatch("twitter", "Twitter/X") == null)
    }

    @Test fun `a link from a platform this file does not know is not called a mismatch`() {
        // Refusing here would block every platform detectPlatform does not name, on a guess.
        assertTrue(VideoLaunch.mismatch("youtube", VideoLaunch.UNKNOWN_PLATFORM) == null)
    }

    @Test fun `a caller that does not care which app opens the link says so and is not refused`() {
        assertTrue(VideoLaunch.mismatch(VideoLaunch.ANY_PLATFORM, "TikTok") == null)
        assertTrue(VideoLaunch.mismatch("ANY", "YouTube") == null)
    }

    @Test fun `the handoff sentence starts with the prefix the engine looks for`() {
        val message = VideoLaunch.message("YouTube", VideoLaunch.decide("YouTube", youtube, startError = null))
        assertTrue(message, message.startsWith(VideoLaunch.HANDOFF_PREFIX))
    }

    @Test fun `the facts say what happened without the sentence saying anything`() {
        val opened = VideoLaunch.facts("YouTube", VideoLaunch.decide("YouTube", youtube, startError = null))
        assertEquals(VideoLaunch.Kind.OPENED.name, opened[ToolFacts.Video.OUTCOME])
        assertEquals("YouTube", opened[ToolFacts.Video.APP])
        assertEquals("YouTube", opened[ToolFacts.Video.PLATFORM])

        val refused = VideoLaunch.facts("YouTube", VideoLaunch.decide("YouTube", handler = null, startError = null))
        assertEquals(VideoLaunch.Kind.REFUSED.name, refused[ToolFacts.Video.OUTCOME])
        assertFalse("a refusal names no app", refused.containsKey(ToolFacts.Video.APP))

        val failed = VideoLaunch.facts("TikTok", VideoLaunch.decide("TikTok", youtube, startError = "boom"))
        assertEquals(VideoLaunch.Kind.FAILED.name, failed[ToolFacts.Video.OUTCOME])

        val mismatch = VideoLaunch.facts("TikTok", VideoLaunch.mismatch("youtube", "TikTok")!!)
        assertEquals(VideoLaunch.Kind.REFUSED.name, mismatch[ToolFacts.Video.OUTCOME])
    }

    @Test fun `an app with no readable label is named by its package`() {
        val unnamed = VideoLaunch.Handler(packageName = "com.example.player", label = "  ")
        val message = VideoLaunch.message("Vimeo", VideoLaunch.decide("Vimeo", unnamed, startError = null))

        assertTrue(message, message.contains("com.example.player"))
    }
}
