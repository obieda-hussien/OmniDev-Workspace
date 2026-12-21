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
