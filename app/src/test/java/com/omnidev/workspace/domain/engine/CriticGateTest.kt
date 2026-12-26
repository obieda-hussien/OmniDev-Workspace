package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The critic is one more model call on every answer, and on a simple task that is a third of the run.
 * These pin when it is worth that call: a clean answer about a clean run does not get one.
 */
class CriticGateTest {
    private val ledger = """
        #1 read_file /tmp/Source.kt — OK
        #2 run_terminal ./gradlew test — OK: BUILD SUCCESSFUL
    """.trimIndent()

    @Test fun aCleanAnswerAboutACleanRunGetsNoCritic() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "I read the file and the build passed.",
            ledger = ledger, hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun anAnswerThatNamesAFileTheLedgerNeverShowedGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I updated /tmp/Other.kt and the build passed.",
            ledger = ledger, hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun aFileTheLedgerDoesShowIsNotAClaim() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "I read /tmp/Source.kt and the build passed.",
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

    @Test fun anEmptyLedgerIsNotEvidenceOfAMissingFile() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "I updated /tmp/Other.kt.", ledger = "", hasFailedCalls = false, unverified = false
        ))
    }

    @Test fun plainWordsAreNotFileClaims() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "The tests pass and nothing else changed.",
            ledger = ledger, hasFailedCalls = false, unverified = false
        ))
    }
}
