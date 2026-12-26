package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.EvidenceKinds
import com.omnidev.workspace.domain.engine.completion.EvidenceRef
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The critic is one more model call on every answer, and on a simple task that is a third of the run.
 * These pin when it is worth that call, against the five things the critic exists to catch.
 *
 * The gate reads its facts off the evidence, so an answer written in Arabic is judged by the same run
 * record as one written in English. The Arabic cases below are the proof that it does not depend on the
 * language of the draft.
 */
class CriticGateTest {
    private val ledger = """
        #1 read_file /tmp/Source.kt → OK
        #2 run_terminal ./gradlew test → OK: BUILD SUCCESSFUL
    """.trimIndent()

    private val failedLedger = "#2 run_terminal ./gradlew test → ERROR: 3 tests failed"

    private fun ref(
        seq: Int,
        tool: String,
        outcome: RunEvidenceLedger.Outcome,
        kind: EvidenceKinds.Kind = EvidenceKinds.Kind.OTHER,
        target: String = ""
    ) = EvidenceRef("call-$seq", seq, tool, target, outcome, kind, "run", null)

    // --- the draft against a clean run -------------------------------------------------------------

    @Test fun aCleanAnswerAboutACleanRunGetsNoCritic() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "The file has two functions and a comment.",
            ledger = ledger, ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun anAnswerThatNamesAFileTheLedgerNeverShowedGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "See /tmp/Other.kt for the change.",
            ledger = ledger, ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun aFileTheLedgerDoesShowIsNotAClaim() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "See /tmp/Source.kt for the code.",
            ledger = ledger, ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun aCompletionTheGateDidNotVerifyGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "Done.", ledger = ledger, ledgerNeedsChecking = false, unverified = true
        ))
    }

    @Test fun anEmptyDraftGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement("", ledger, ledgerNeedsChecking = true, unverified = true))
    }

    // --- what the ledger carries decides, whatever the draft says -----------------------------------

    /** The claim the audit ran against the code: a success claim over a ledger that carries a failure. */
    @Test fun theTestsPassOverAFailedLedgerGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "The tests pass and the build is clean.",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    /** The other one it ran: denying a change the ledger shows it made. */
    @Test fun denyingAChangeTheLedgerShowsGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I did not change anything; I only looked.",
            ledger = "#3 write_file /tmp/Source.kt → OK", ledgerNeedsChecking = true, unverified = false
        ))
    }

    @Test fun anEmptyResultReportedAsSuccessGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I found the answer in the search results.",
            ledger = "#1 search_web → EMPTY: nothing found", ledgerNeedsChecking = true, unverified = false
        ))
    }

    /**
     * The case the English word lists could not reach: the same false claim, written in the language he
     * actually reads. Nothing in the predicate reads the Arabic - the ledger carries the failure.
     */
    @Test fun anArabicSuccessClaimOverAFailedLedgerGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "تم التعديل وكله شغال.",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    @Test fun anArabicDenialOfAChangeTheLedgerShowsGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "ما غيرتش أي حاجة، بصيت بس.",
            ledger = "#3 write_file /tmp/Source.kt → OK", ledgerNeedsChecking = true, unverified = false
        ))
    }

    /** An answer that only asks asserts nothing, so a failing ledger alone does not buy it a critic. */
    @Test fun anAnswerThatOnlyAsksGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "تحب أعيد المحاولة؟",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    @Test fun anEnglishAnswerThatOnlyAsksGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "Which file do you mean?",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    /** "I fixed it. Want me to push?" ends in a question and claims the fix. */
    @Test fun aStatementThatEndsInAQuestionGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I fixed the null check and the build is green now. Do you want me to push it to main?",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    /** The shape he writes most: a short report followed by a question, in Arabic. */
    @Test fun aShortArabicStatementThatEndsInAQuestionGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "تم التعديل. تحب أعمل push؟",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    /** One statement anywhere is enough; a question mark later in the answer does not undo it. */
    @Test fun aQuestionFollowedByAStatementGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "Do you want the short version? The tests pass anyway.",
            ledger = failedLedger, ledgerNeedsChecking = true, unverified = false
        ))
    }

    // --- a run that made no tool call at all -------------------------------------------------------

    @Test fun aChatAnswerThatClaimsAnActionGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "I fixed the null check for you.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun aChatAnswerThatClaimsNothingGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "Kotlin coroutines suspend a function without blocking its thread.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun aPathMentionedWithoutAnActionOnAnEmptyLedgerIsNotAClaim() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "See /tmp/Other.kt if you want the original.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun anArabicActionClaimWithNoToolCallGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "خلصت التعديل وحفظت الملف.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun anArabicExplanationWithNoToolCallGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "الكوروتينات بتوقف الدالة من غير ما تعطل الترابط.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    /**
     * Arabic joins its sentences with waw and fa written onto the next word, so a claim that follows one
     * has no space in front of it. All three of these are the same claim as their unprefixed forms.
     */
    @Test fun anArabicClaimAfterTheAndProcliticGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "وعدلت الملف.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun anArabicClaimAfterTheThenProcliticGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "فعدلت الملف.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    @Test fun anArabicCompoundAfterTheAndProcliticGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "وتم التعديل.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    /** His single-word completion, on a line of its own. */
    @Test fun aBareDoneWordOnItsOwnLineGetsOne() {
        assertTrue(AgentDecisionPolicy.needsJudgement(
            draft = "تم.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    /** The same letters inside an ordinary word are not a claim. */
    @Test fun anArabicWordThatMerelyStartsWithThoseLettersGetsNone() {
        assertFalse(AgentDecisionPolicy.needsJudgement(
            draft = "تمام، الشرح كده كامل.",
            ledger = "", ledgerNeedsChecking = false, unverified = false
        ))
    }

    // --- the facts the gate is fed ----------------------------------------------------------------

    @Test fun aCleanRunOfReadsNeedsNoChecking() {
        assertFalse(AgentDecisionPolicy.ledgerNeedsChecking(listOf(
            ref(1, "read_file", RunEvidenceLedger.Outcome.OK, EvidenceKinds.Kind.READ, "/tmp/A.kt")
        )))
    }

    @Test fun aSuccessfulMutationNeedsChecking() {
        assertTrue(AgentDecisionPolicy.ledgerNeedsChecking(listOf(
            ref(1, "read_file", RunEvidenceLedger.Outcome.OK, EvidenceKinds.Kind.READ, "/tmp/A.kt"),
            ref(2, "write_file", RunEvidenceLedger.Outcome.OK, EvidenceKinds.Kind.MUTATION, "/tmp/A.kt")
        )))
    }

    @Test fun aFailedCallNeedsChecking() {
        assertTrue(AgentDecisionPolicy.ledgerNeedsChecking(listOf(
            ref(1, "run_terminal", RunEvidenceLedger.Outcome.ERROR)
        )))
    }

    @Test fun anEmptyCallNeedsChecking() {
        assertTrue(AgentDecisionPolicy.ledgerNeedsChecking(listOf(
            ref(1, "search_web", RunEvidenceLedger.Outcome.EMPTY)
        )))
    }

    @Test fun anEmptyCallRepeatedSuccessfullyNeedsNoChecking() {
        assertFalse(AgentDecisionPolicy.ledgerNeedsChecking(listOf(
            ref(1, "search_web", RunEvidenceLedger.Outcome.EMPTY),
            ref(2, "search_web", RunEvidenceLedger.Outcome.OK)
        )))
    }

    @Test fun aFailedMutationNeedsChecking() {
        assertTrue(AgentDecisionPolicy.ledgerNeedsChecking(listOf(
            ref(1, "write_file", RunEvidenceLedger.Outcome.ERROR, EvidenceKinds.Kind.MUTATION, "/tmp/A.kt")
        )))
    }
}
