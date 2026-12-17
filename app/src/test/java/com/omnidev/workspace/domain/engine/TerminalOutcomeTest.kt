package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalOutcomeTest {
    private val sentence = "I couldn't reach search YouTube (HTTP 503) after retrying. Nothing was opened or changed."

    @Test fun aRetryableToolFailureIsTypedAndKeepsItsSubject() {
        val outcome = requireNotNull(
            TerminalOutcome.of(RuntimeNotice.ToolFailure("search YouTube", "HTTP 503", transient = true), sentence)
        )
        assertEquals(TerminalOutcome.Kind.TRANSIENT_TOOL_FAILURE, outcome.kind)
        assertEquals(sentence, outcome.sentence)
        assertEquals("search YouTube", outcome.subject)
        assertEquals("HTTP 503", outcome.detail)
    }

    @Test fun aFailureARetryCannotFixIsNotCalledTransient() {
        val outcome = requireNotNull(
            TerminalOutcome.of(RuntimeNotice.ToolFailure("read file", null, transient = false), sentence)
        )
        assertEquals(TerminalOutcome.Kind.TOOL_FAILURE, outcome.kind)
        assertNull(outcome.detail)
    }

    @Test fun aSpentBudgetWithoutAToolFailureIsItsOwnKind() {
        val outcome = TerminalOutcome.exhausted(null, sentence)
        assertEquals(TerminalOutcome.Kind.RECOVERY_EXHAUSTED, outcome.kind)
        assertEquals(sentence, outcome.sentence)
        assertNull(outcome.subject)
    }

    @Test fun aSpentBudgetOnAToolFailureKeepsTheToolAsTheReason() {
        val notice = RuntimeNotice.ToolFailure("search YouTube", "HTTP 503", transient = true)
        assertEquals(TerminalOutcome.Kind.TRANSIENT_TOOL_FAILURE, TerminalOutcome.exhausted(notice, sentence).kind)
    }

    @Test fun aNonToolNoticeIsNotAToolOutcome() {
        assertNull(TerminalOutcome.of(RuntimeNotice.Permission, sentence))
        assertNull(TerminalOutcome.of(null, sentence))
    }

    @Test fun theConsoleLineNamesTheCauseAndCarriesNoSentence() {
        val outcome = TerminalOutcome.of(
            RuntimeNotice.ToolFailure("search YouTube", "HTTP 503", transient = true), sentence
        )
        val line = requireNotNull(outcome).diagnostics()
        assertTrue(line, line.contains("transient tool failure"))
        assertTrue(line, line.contains("subject=search YouTube"))
        assertTrue(line, line.contains("detail=HTTP 503"))
        assertFalse(line, line.contains(sentence))
        assertFalse(line, line.contains("NO_VERIFIED_PROGRESS"))
    }

    @Test fun anExhaustedConsoleLineCarriesNoGoalText() {
        val line = TerminalOutcome.exhausted(null, sentence).diagnostics()
        assertTrue(line, line.contains("recovery exhausted"))
        assertFalse(line, line.contains(sentence))
    }
}
