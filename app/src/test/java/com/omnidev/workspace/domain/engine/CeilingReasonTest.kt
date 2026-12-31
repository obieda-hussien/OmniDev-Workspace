package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The reason a run gives when the ceiling refuses its next request. The order is the point: the source
 * closest to the cause wins, and a run that knows nothing says nothing rather than inventing one.
 *
 * The reason is a kind and its knowledge, never a sentence: the sentence is built in the conversation's
 * language, which is what keeps an Arabic ending free of English clauses.
 */
class CeilingReasonTest {
    @Test fun `planning's own diagnostic comes first`() {
        assertEquals(
            CeilingReason.Planning("MALFORMED_JSON"),
            CeilingReason.of("MALFORMED_JSON", RuntimeNotice.ToolFailure("open_app", "not installed", false), CeilingReason.AnswerRefused("a draft"))
        )
    }

    @Test fun `a step failure is the reason when planning had none`() {
        assertEquals(
            CeilingReason.LastStep(RuntimeNotice.ToolFailure("open_app", "not installed", false)),
            CeilingReason.of(null, RuntimeNotice.ToolFailure("open_app", "not installed", false), CeilingReason.AnswerRefused("a draft"))
        )
    }

    @Test fun `the last refused answer is the reason when nothing else is set`() {
        assertEquals(
            CeilingReason.AnswerRefused("the finish gate wanted evidence"),
            CeilingReason.of("  ", null, CeilingReason.AnswerRefused("the finish gate wanted evidence"))
        )
    }

    @Test fun `a run that knows nothing says nothing`() {
        assertNull(CeilingReason.of(null, null, null))
    }

    @Test fun `a stalled step is the reason, and it carries the part in the person's words`() {
        val stalled = CeilingReason.UnfinishedStep(RuntimeNotice.UnfinishedStep("take a screenshot"))
        assertEquals(stalled, CeilingReason.of(null, null, stalled))
        // The ending words it in the conversation's language; the reason itself carries no sentence.
        assertEquals("it stopped at: take a screenshot", RuntimeCopy.ceilingReasonEnglish(stalled))
    }

    @Test fun `a spent recovery budget still names the tool that failed`() {
        val notice = RuntimeNotice.Exhausted(RuntimeNotice.ToolFailure("read_file", "permission denied", false))
        assertEquals(CeilingReason.LastStep(notice), CeilingReason.of(null, notice, null))
        assertEquals(
            "the last step failed: read_file: permission denied",
            RuntimeCopy.ceilingReasonEnglish(CeilingReason.LastStep(notice))
        )
    }

    @Test fun `a notice with no detail is still a reason`() {
        assertEquals(
            "the last step failed: Android refused the step for a missing permission",
            RuntimeCopy.ceilingReasonEnglish(CeilingReason.LastStep(RuntimeNotice.Permission))
        )
    }
}
