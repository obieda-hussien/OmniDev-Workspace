package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunEndingTest {
    private val sentence = "I couldn't reach search YouTube (HTTP 503) after retrying. Nothing was opened or changed."
    private val terminal = TerminalOutcome(
        kind = TerminalOutcome.Kind.TRANSIENT_TOOL_FAILURE,
        sentence = sentence,
        subject = "search YouTube",
        detail = "HTTP 503",
    )
    private val internalReason =
        "NO_VERIFIED_PROGRESS: Focus, decomposition and alternate-path recovery reached their limit."

    @Test fun aKnownCauseIsRecordedAsAFailure() {
        assertEquals(RunEnding.FAILED, RunEnding.status(terminal))
        assertEquals(RunEnding.INTERRUPTED, RunEnding.status(null))
    }

    @Test fun aKnownCauseIsDeliveredAsOnePlainSentence() {
        val message = RunEnding.message(terminal, internalReason, "Half a paragraph the model had drafted")
        assertEquals(MessageRole.ASSISTANT, message.role)
        assertEquals(sentence, message.content)
    }

    @Test fun aKnownCauseBuildsNoCheckpointAndNoReasonLine() {
        val content = RunEnding.message(terminal, internalReason, "Half a paragraph").content
        assertFalse(content, content.contains("Execution checkpoint"))
        assertFalse(content, content.contains("NO_VERIFIED_PROGRESS"))
        assertFalse(content, content.contains("Half a paragraph"))
        assertFalse(content, content.contains("What I had written before I stopped"))
    }

    @Test fun anUnknownCauseKeepsTheInterruptionCheckpoint() {
        val content = RunEnding.message(null, internalReason, "Half a paragraph").content
        assertTrue(content, content.contains("What I had written before I stopped"))
        assertTrue(content, content.contains("Half a paragraph"))
        assertFalse(content, content.contains("NO_VERIFIED_PROGRESS"))
    }

    @Test fun theStatusLabelsStayDistinct() {
        assertEquals("Failed", RunEnding.FAILED)
        assertEquals("Completed", RunEnding.COMPLETED)
        assertTrue(RunEnding.INTERRUPTED != RunEnding.FAILED)
    }

    @Test fun aCeilingWithNothingKnownStillSaysWhatSurvived() {
        assertEquals(
            "I stopped because this run reached its limit of 8 model requests. " +
                "What is above is what finished. Ask me again and I will pick up from there, " +
                "or split the request into smaller parts.",
            RunEnding.ceilingReport(8)
        )
    }

    /**
     * A ceiling sentence that reports only the limit leaves the person with nothing to act on. The run
     * knew which request it could not make and why it could not finish; the sentence carries both.
     */
    @Test fun aCeilingNamesTheRefusedRequestAndTheReasonItHad() {
        assertEquals(
            "I stopped because this run reached its limit of 8 model requests. " +
                "The request I could not make was the one for planning. " +
                "The last thing I knew: planning said MALFORMED_JSON. " +
                "What is above is what finished. Ask me again and I will pick up from there, " +
                "or split the request into smaller parts.",
            RunEnding.ceilingReport(8, "planning", CeilingReason.Planning("MALFORMED_JSON"))
        )
    }

    @Test fun aCeilingWithNoKnownReasonStillNamesTheRequest() {
        assertEquals(
            "I stopped because this run reached its limit of 3 model requests. " +
                "The request I could not make was the one for the turn. " +
                "What is above is what finished. Ask me again and I will pick up from there, " +
                "or split the request into smaller parts.",
            RunEnding.ceilingReport(3, "the turn", CeilingReason.of(null, null, null))
        )
    }

    /**
     * The ending asks for its sentence in the conversation's language instead of carrying prose of its
     * own: the wording lives in the translation resources, and the notice says which ending it is.
     */
    @Test fun theEndingAsksForItsSentenceInTheConversationsLanguage() {
        val asked = mutableListOf<Pair<RuntimeNotice, ConversationLanguage>>()
        RuntimeCopy.installTextProvider { notice, language ->
            asked += notice to language
            if (language == ConversationLanguage.ARABIC) "\u0639\u0631\u0628\u064a" else null
        }
        try {
            val ceiling = RunEnding.ceilingReport(8, "planning", CeilingReason.Planning("MALFORMED_JSON"), ConversationLanguage.ARABIC)
            assertEquals("\u0639\u0631\u0628\u064a", ceiling)
            assertEquals(
                "the ceiling ending says how many requests, what was refused and why",
                RuntimeNotice.CeilingReached(8, "planning", CeilingReason.Planning("MALFORMED_JSON")),
                asked.last().first
            )
            assertEquals(ConversationLanguage.ARABIC, asked.last().second)

            val planning = RunEnding.planningReport("PLANNING_PROVIDER_UNAVAILABLE", null, ConversationLanguage.ARABIC)
            assertEquals("\u0639\u0631\u0628\u064a", planning)
            assertEquals(RuntimeNotice.PlanningFailed("PLANNING_PROVIDER_UNAVAILABLE", null), asked.last().first)
        } finally {
            RuntimeCopy.installTextProvider(null)
        }
    }

    @Test fun anEnglishEndingIsUnchangedWithoutAProvider() {
        assertEquals(
            "I stopped because this run reached its limit of 8 model requests. " +
                "What is above is what finished. Ask me again and I will pick up from there, " +
                "or split the request into smaller parts.",
            RunEnding.ceilingReport(8)
        )
        assertEquals(
            "Stopped before this run could plan: the request that builds the plan failed. " +
                "Nothing after this point was attempted.",
            RunEnding.planningReport("PLANNING_PROVIDER_UNAVAILABLE")
        )
    }

    @Test fun anArabicConversationReadsAnArabicCheckpoint() {
        val label = "\u0627\u0644\u0644\u064a \u0643\u0646\u062a \u0643\u062a\u0628\u062a\u0647 \u0642\u0628\u0644 \u0645\u0627 \u0623\u0642\u0641:"
        RuntimeCopy.installTextProvider { notice, language ->
            when {
                notice is RuntimeNotice.DraftKept && language == ConversationLanguage.ARABIC -> label
                language == ConversationLanguage.ARABIC -> "\u062a\u0639\u0630\u0631\u062a\u060c \u0645\u0641\u064a\u0634 \u062d\u0627\u062c\u0629 \u0627\u062a\u063a\u064a\u0631\u062a."
                else -> null
            }
        }
        try {
            val content = RunEnding.message(null, internalReason, "Half a paragraph", ConversationLanguage.ARABIC).content
            assertTrue(content, content.contains(label))
            assertFalse(content, content.contains("What I had written before I stopped"))
            assertFalse(content, content.contains("NO_VERIFIED_PROGRESS"))
        } finally {
            RuntimeCopy.installTextProvider(null)
        }
    }
}
