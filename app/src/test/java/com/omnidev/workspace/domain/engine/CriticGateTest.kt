package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The critic is one more model call on every answer, and on a simple task that is a third of the run.
 * These pin when it is worth that call, against the five things the critic exists to catch.
 */
class CriticGateTest {
    private val ledger = """
        #1 read_file /tmp/Source.kt — OK
        #2 run_terminal ./gradlew test — OK: BUILD SUCCESSFUL
    """.trimIndent()

    @Test fun aCleanAnswerAboutACleanRunGetsNoCritic() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "The file has two functions and a comment.",
            ledger = ledger, hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun anAnswerThatNamesAFileTheLedgerNeverShowedGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "See /tmp/Other.kt for the change.",
            ledger = ledger, hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun aFileTheLedgerDoesShowIsNotAClaim() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "See /tmp/Source.kt for the code.",
            ledger = ledger, hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun aRunWithFailedCallsAlwaysGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "Done.", ledger = ledger, hasFailedCalls = true, unverified = false
        ))
    }

    @Test fun aCompletionTheGateDidNotVerifyGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "Done.", ledger = ledger, hasFailedCalls = false, unverified = true
        ))
    }

    @Test fun anEmptyDraftGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement("", ledger, hasFailedCalls = true, unverified = true))
    }

    /** The claim the audit ran against the code: a success claim over a ledger that carries a failure. */
    @Test fun theTestsPassOverAFailedLedgerGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "The tests pass and the build is clean.",
            ledger = "#2 run_terminal ./gradlew test — failed: 3 tests failed",
            hasFailedCalls = false, unverified = false
        ))
    }

    /** The other one it ran: denying a change the ledger shows it made. */
    @Test fun denyingAChangeTheLedgerShowsGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I did not change anything; I only looked.",
            ledger = "#3 write_file /tmp/Source.kt — OK",
            hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun anEmptyResultReportedAsSuccessGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I found the answer in the search results.",
            ledger = "#1 search_web — EMPTY: nothing found",
            hasFailedCalls = false, unverified = false
        ))
    }

    /** A chat answer that claims it did something, with no tool call at all. */
    @Test fun aChatAnswerThatClaimsAnActionGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I fixed the null check for you.",
            ledger = "", hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun aChatAnswerThatClaimsNothingGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "Kotlin coroutines suspend a function without blocking its thread.",
            ledger = "", hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun aPathMentionedWithoutAnActionOnAnEmptyLedgerIsNotAClaim() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "See /tmp/Other.kt if you want the original.",
            ledger = "", hasFailedCalls = false, unverified = false
        ))
    }
}
