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
    fun `a blocked backend names the cause and one action instead of the generic sentence`() {
        val generic = RuntimeCopy.text(RuntimeNotice.Exhausted(null, earlierWorkKept = false))
        val shell = RuntimeCopy.text(RuntimeNotice.BackendUnavailable("android-shell"))
        val termux = RuntimeCopy.text(RuntimeNotice.BackendUnavailable("termux"))

        assertTrue(shell, shell.contains("Shizuku"))
        assertTrue(shell, shell.contains("app manager"))
        assertFalse(shell, shell == generic)
        assertTrue(termux, termux.contains("Termux"))
        assertFalse("the copy must not claim which setting is missing", termux.contains("is missing"))
        assertFalse(
            "an unknown backend is not described as Shizuku",
            RuntimeCopy.text(RuntimeNotice.BackendUnavailable("something-new")).contains("Shizuku")
        )
        for (sentence in listOf(shell, termux)) {
            assertFalse(sentence, RuntimeCopy.looksMachine(sentence))
            assertFalse(sentence, sentence.contains("Nothing was opened or changed") && sentence.length < 80)
        }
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

    @Test
    fun `an exhausted run that already did work does not claim nothing changed`() {
        val failedTool = RuntimeNotice.ToolFailure("social media video", null, transient = true)

        val sentence = RuntimeCopy.text(RuntimeNotice.Exhausted(failedTool, earlierWorkKept = true))

        assertFalse(sentence, sentence.contains("Nothing was opened or changed"))
        assertTrue(sentence, sentence.contains("What already finished is kept"))
        // Without earlier work the failing tool's own sentence is still the answer.
        val alone = RuntimeCopy.text(RuntimeNotice.Exhausted(failedTool))
        assertEquals(RuntimeCopy.english(failedTool), alone)
        assertTrue(alone, alone.contains("couldn't reach social media video"))
    }

    @Test
    fun `a run waiting on the user says what to do`() {
        val sentence = RuntimeCopy.errorSummary("USER_ACTION_REQUIRED: awaiting approval")

        assertTrue(sentence, sentence.contains("finish the Android prompt"))
        assertFalse(sentence, sentence.contains("USER_ACTION_REQUIRED"))
    }

    @Test
    fun `a GitHub sign-in blocker points at Settings`() {
        val sentence = RuntimeCopy.errorSummary("GITHUB_AUTH_REQUIRED")

        assertTrue(sentence, sentence.contains("GitHub"))
        assertTrue(sentence, sentence.contains("Settings"))
        assertFalse(sentence, sentence.contains("GITHUB_"))
    }

    /**
     * A conversation held in Arabic must not read an English runtime sentence. The provider stands
     * in for the app's resources, so a sentence that comes back English proves the code kept its
     * English constant instead of asking the provider with the conversation's language.
     */
    @Test
    fun `an Arabic conversation gets Arabic from every runtime sentence path`() {
        val asked = mutableListOf<Pair<RuntimeNotice, ConversationLanguage>>()
        RuntimeCopy.installTextProvider { notice, language ->
            asked += notice to language
            when (language) {
                ConversationLanguage.ENGLISH -> null
                ConversationLanguage.ARABIC -> "AR:" + notice::class.simpleName
            }
        }
        try {
            val arabic = listOf(
                RuntimeCopy.errorSummary("NO_VERIFIED_PROGRESS: recovery reached its limit", ConversationLanguage.ARABIC),
                RuntimeCopy.errorSummary("USER_ACTION_REQUIRED: awaiting approval", ConversationLanguage.ARABIC),
                RuntimeCopy.errorSummary("", ConversationLanguage.ARABIC),
                RuntimeCopy.interruption("TOOL_TRANSIENT_FAILURE", ConversationLanguage.ARABIC),
                RuntimeCopy.exhausted(null, ConversationLanguage.ARABIC),
                RuntimeCopy.toolFailure("social_media_video", "TOOL_TRANSIENT_FAILURE", "HTTP 502", ConversationLanguage.ARABIC),
            )
            for (sentence in arabic) {
                assertTrue(sentence, sentence.startsWith("AR:"))
            }
            assertTrue("the provider must be asked in the conversation's language", asked.isNotEmpty())
            assertTrue(asked.all { it.second == ConversationLanguage.ARABIC })
        } finally {
            RuntimeCopy.installTextProvider(null)
        }
    }

    @Test
    fun `the English path is unchanged and still asks in English`() {
        val asked = mutableListOf<ConversationLanguage>()
        RuntimeCopy.installTextProvider { _, language ->
            asked += language
            null
        }
        try {
            assertEquals(
                RuntimeCopy.english(RuntimeNotice.Unavailable),
                RuntimeCopy.errorSummary("TOOL_TRANSIENT_FAILURE", ConversationLanguage.ENGLISH),
            )
            assertEquals(
                RuntimeCopy.english(RuntimeNotice.UserAction),
                RuntimeCopy.errorSummary("USER_ACTION_REQUIRED: awaiting approval", ConversationLanguage.ENGLISH),
            )
            assertEquals(
                RuntimeCopy.english(RuntimeNotice.Exhausted()),
                RuntimeCopy.exhausted(null, ConversationLanguage.ENGLISH),
            )
            assertEquals(
                RuntimeCopy.english(RuntimeNotice.Generic),
                RuntimeCopy.interruption(null, ConversationLanguage.ENGLISH),
            )
        } finally {
            RuntimeCopy.installTextProvider(null)
        }
        assertTrue(asked.isNotEmpty())
        assertTrue(asked.all { it == ConversationLanguage.ENGLISH })
    }

    @Test
    fun `a step the run did not finish is named, in his words and with no counters`() {
        val named = RuntimeCopy.english(RuntimeNotice.UnfinishedStep("take a screenshot"))
        assertEquals("I stopped at: take a screenshot. What came before it is kept.", named)
        assertFalse(named.contains("Recovery"))
        assertFalse(named.contains("step 2"))
        val unnamed = RuntimeCopy.english(RuntimeNotice.UnfinishedStep(null))
        assertEquals("I stopped before finishing that step. What already finished is kept.", unnamed)
    }

    @Test
    fun `an app the runtime opened is named in the sentence`() {
        assertEquals("Opened YouTube.", RuntimeCopy.english(RuntimeNotice.AppOpened("YouTube")))
    }

    @Test
    fun `a tool failure sentence is English only when no resources are installed`() {
        val sentence = ToolFailureNotice.sentence("social_media_video", "TOOL_TRANSIENT_FAILURE", "HTTP 503", action = "search_youtube")

        assertEquals(ToolFailureNotice.english("search YouTube", transient = true, detail = "HTTP 503"), sentence)
    }
}
