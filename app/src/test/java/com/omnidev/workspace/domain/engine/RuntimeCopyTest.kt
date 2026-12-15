package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeCopyTest {

    @Test
    fun `an exhausted budget never shows the runtime's own recovery text`() {
        val sentence = RuntimeCopy.exhausted(null)

        assertFalse(sentence.contains("NO_VERIFIED_PROGRESS"))
        assertFalse(sentence.contains("Focus, decomposition"))
        assertFalse(sentence.contains("iteration"))
        assertTrue(sentence.contains("Nothing was opened or changed"))
    }

    @Test
    fun `an exhausted budget reuses the failing tool's sentence`() {
        val failure = ToolFailureNotice.sentence("social_media_video", "TOOL_TRANSIENT_FAILURE", "HTTP 502")

        assertEquals(failure, RuntimeCopy.exhausted(failure))
    }

    @Test
    fun `a machine message becomes one sentence about what it means`() {
        val raw = listOf(
            "NO_VERIFIED_PROGRESS: Focus, decomposition and alternate-path recovery reached their limit. " +
                "Verified work is saved. I need you to provide a way to verify this step or share its result: search YouTube",
            "Agent reached maximum iterations (40) without completing.",
            "Execution remains unverified after a failed tool batch: {\"class\":\"TOOL_TRANSIENT_FAILURE\"}",
            "RUNTIME_BACKEND_BLOCKED: Shizuku unavailable\nblocked=1",
        )

        for (message in raw) {
            val sentence = RuntimeCopy.errorSummary(message)
            assertFalse(sentence, sentence.contains("NO_VERIFIED_PROGRESS"))
            assertFalse(sentence, sentence.contains("iteration"))
            assertFalse(sentence, sentence.contains("class="))
            assertFalse(sentence, sentence.contains("{"))
            assertFalse(sentence, sentence.contains("RUNTIME_BACKEND"))
            assertTrue(sentence, sentence.endsWith("."))
            assertTrue(sentence, sentence.contains("Nothing was opened or changed") || sentence.contains("not available"))
        }
    }

    @Test
    fun `prose passes through unchanged`() {
        val prose = "I couldn't reach search youtube (HTTP 502) after retrying. Nothing was opened or changed."

        assertEquals(prose, RuntimeCopy.errorSummary(prose))
    }

    @Test
    fun `a transient failure code reads as a temporary outage`() {
        val sentence = RuntimeCopy.errorSummary("TOOL_TRANSIENT_FAILURE")

        assertTrue(sentence.contains("temporarily unavailable"))
        assertFalse(sentence.contains("TOOL_"))
    }

    @Test
    fun `an uncertain mutation asks for a check instead of a retry`() {
        val sentence = RuntimeCopy.errorSummary("MUTATION_OUTCOME_UNKNOWN: termux did not report the outcome")

        assertTrue(sentence.contains("could not confirm"))
        assertFalse(sentence.contains("MUTATION_OUTCOME_UNKNOWN"))
    }

    @Test
    fun `the app's resources decide the sentence and the conversation language reaches them`() {
        val seen = mutableListOf<ConversationLanguage>()
        RuntimeCopy.installTextProvider { notice, language ->
            seen += language
            if (notice is RuntimeNotice.Exhausted) "sentence in $language" else null
        }
        try {
            assertEquals(
                "sentence in ARABIC",
                RuntimeCopy.text(RuntimeNotice.Exhausted(null), ConversationLanguage.ARABIC),
            )
            assertEquals(
                "sentence in ENGLISH",
                RuntimeCopy.text(RuntimeNotice.Exhausted(null), ConversationLanguage.ENGLISH),
            )
        } finally {
            RuntimeCopy.installTextProvider(null)
        }
        assertEquals(
            listOf(ConversationLanguage.ARABIC, ConversationLanguage.ENGLISH),
            seen,
        )
        // With no provider installed the English fallback still reads as a sentence.
        assertTrue(RuntimeCopy.text(RuntimeNotice.Exhausted(null)).contains("Nothing was opened or changed"))
    }
}
