package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The row under a finished message is the only place a release build can say what a run cost: the
 * console that used to show it is debug-only. These pin the words it is allowed to use.
 */
class RunDetailsTest {
    private fun report(status: FinishStatus, verified: Boolean) = CompletionReport(
        runId = "run-1", workerId = null, status = status, summary = "summary", verified = verified,
        criteria = emptyList(), evidence = emptyList(), problems = emptyList(), ledgerDigest = "digest"
    )

    @Test fun oneCallIsNotPluralised() {
        assertEquals("1 model call · 900 tokens", RunDetails(calls = 1, tokens = 900, elapsedMs = 0).render())
    }

    @Test fun aRealRunShowsCallsTokensTimeAndEnding() {
        val details = RunDetails(calls = 7, tokens = 41_203, elapsedMs = 252_000, ending = "completed")
        assertEquals("7 model calls · 41,203 tokens · 4m 12s · completed", details.render())
    }

    @Test fun secondsAreSecondsAndWholeMinutesHaveNoZeroSeconds() {
        assertEquals("38s", RunDetails(1, 0, 38_000).render().substringAfter("model call · "))
        assertEquals("2m", RunDetails(1, 0, 120_000).render().substringAfter("model call · "))
    }

    @Test fun aRunWithNoTokensDoesNotInventThem() {
        assertEquals("3 model calls · 5s", RunDetails(3, 0, 5_000).render())
    }

    @Test fun aVerifiedCompletionSaysSo() {
        assertEquals("completed", RunDetails.endingOf(report(FinishStatus.COMPLETED, true), protocolOnly = false))
    }

    @Test fun aCompletionTheRuntimeDidNotVerifyIsNotCalledCompleted() {
        assertEquals("completed, unverified", RunDetails.endingOf(report(FinishStatus.COMPLETED, false), protocolOnly = false))
    }

    @Test fun everyOtherEndingIsNamedAsItIs() {
        assertEquals("failed", RunDetails.endingOf(report(FinishStatus.FAILED, false), protocolOnly = false))
        assertEquals("blocked", RunDetails.endingOf(report(FinishStatus.BLOCKED, false), protocolOnly = false))
        assertEquals("awaiting approval", RunDetails.endingOf(report(FinishStatus.AWAITING_APPROVAL, false), protocolOnly = false))
        assertEquals("incomplete", RunDetails.endingOf(report(FinishStatus.INCOMPLETE, false), protocolOnly = false))
    }

    @Test fun aRunWithNoFinishReportClaimsNoEnding() {
        assertEquals("", RunDetails.endingOf(null, protocolOnly = false))
        assertTrue(RunDetails(calls = 2, tokens = 10, elapsedMs = 0).render().endsWith("tokens"))
    }

    @Test fun aProtocolOnlyRunSaysItProducedNoAnswer() {
        assertEquals("no answer produced", RunDetails.endingOf(null, protocolOnly = true))
    }
}
