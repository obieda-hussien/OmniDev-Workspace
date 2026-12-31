package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A request becomes several steps only when it names its own parts. Everything else keeps the
 * single generic step, because an invented step is a promise the run never made.
 */
class RequestStepsTest {

    @Test
    fun `a numbered list becomes a step per item`() {
        val request = """
            1. Open the app drawer
            2. Take a screenshot
            3. Send it to Omar
        """.trimIndent()
        assertEquals(
            listOf("Open the app drawer", "Take a screenshot", "Send it to Omar"),
            RequestSteps.of(request)
        )
    }

    @Test
    fun `bullets and arabic digits are lists too`() {
        assertEquals(listOf("back up the photos", "clear the cache"), RequestSteps.of("- back up the photos\n- clear the cache"))
        assertEquals(listOf("افتح الإعدادات", "اقفل الواي فاي"), RequestSteps.of("١. افتح الإعدادات\n٢. اقفل الواي فاي"))
    }

    @Test
    fun `a request that names its order becomes two steps`() {
        assertEquals(
            listOf("open YouTube", "take a screenshot"),
            RequestSteps.of("first open YouTube, then take a screenshot")
        )
        assertEquals(
            listOf("افتح الإعدادات", "اقفل الواي فاي"),
            RequestSteps.of("أولاً افتح الإعدادات ثم اقفل الواي فاي")
        )
        // Every part of the chain, not the first two with the third buried in the second.
        assertEquals(
            listOf("open the settings", "turn off wifi", "take a screenshot"),
            RequestSteps.of("first open the settings, then turn off wifi, then take a screenshot")
        )
    }

    @Test
    fun `the letters of a word are not a continuation marker`() {
        // "ثمرة" contains the letters of "ثم"; only the standalone word starts a part.
        assertEquals(
            listOf("اكتب كلمة ثمرة،", "ترجمها"),
            RequestSteps.of("أولاً اكتب كلمة ثمرة، ثم ترجمها").map { it.trimEnd('\u060C') }
        )
    }

    @Test
    fun `one request stays one step`() {
        assertTrue(RequestSteps.of("open YouTube").isEmpty())
        assertTrue(RequestSteps.of("what is the weather").isEmpty())
        assertTrue(RequestSteps.of("").isEmpty())
    }

    @Test
    fun `and is not an enumeration`() {
        // Two calls, one thing asked for. Splitting this would invent a step.
        assertTrue(RequestSteps.of("open YouTube and search for a video").isEmpty())
        assertTrue(RequestSteps.of("افتح يوتيوب وابحث عن فيديو").isEmpty())
    }

    @Test
    fun `a list too long to promise, or a part it cannot read, falls back`() {
        val six = (1..6).joinToString("\n") { "$it. do part $it" }
        assertTrue(RequestSteps.of(six).isEmpty())
        val mixed = "1. open the settings\nand then do something else entirely"
        assertTrue(RequestSteps.of(mixed).isEmpty())
        val tooLong = "1. " + "x".repeat(240) + "\n2. take a screenshot"
        assertTrue(RequestSteps.of(tooLong).isEmpty())
    }
}
