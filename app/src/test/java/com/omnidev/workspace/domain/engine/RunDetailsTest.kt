package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The row under a finished message is the only place a release build can say what a run cost: the
 * console that used to show it is debug-only. These pin the words it may use and the arithmetic
 * behind them.
 */
class RunDetailsTest {
    private fun report(status: FinishStatus, verified: Boolean) = CompletionReport(
        runId = "run-1", workerId = null, status = status, summary = "summary", verified = verified,
        criteria = emptyList(), evidence = emptyList(), problems = emptyList(), ledgerDigest = "digest"
    )

    @Test fun oneCallIsNotPluralised() {
        assertEquals("1 model call · 600 in / 300 out", RunDetails(calls = 1, inputTokens = 600, outputTokens = 300).render())
    }

    @Test fun aRealRunShowsCallsTokensTheLargestCallTimeAndEnding() {
        val details = RunDetails(calls = 7, inputTokens = 38_900, outputTokens = 2_303,
            maxCallTokens = 5_412, elapsedMs = 252_000, ending = "completed")
        assertEquals("7 model calls · 38,900 in / 2,303 out · max call 5,412 · 4m 12s · completed", details.render())
    }

    @Test fun anEstimatedTotalIsMarkedRatherThanPresentedAsMeasured() {
        val details = RunDetails(calls = 2, inputTokens = 1_000, outputTokens = 200, estimated = true)
        assertTrue(details.render(), details.render().contains("· ~1,000 in / ~200 out"))
    }

    @Test fun aResumedRunSaysItsCountersCoverOnlyItsSegment() {
        val details = RunDetails(calls = 2, inputTokens = 10, outputTokens = 5, resumed = true)
        assertTrue(details.render(), details.render().startsWith("2 model calls (resumed segment)"))
    }

    @Test fun secondsAreSecondsAndWholeMinutesHaveNoZeroSeconds() {
        assertEquals("38s", RunDetails(1, elapsedMs = 38_000).render().substringAfter("1 model call · "))
        assertEquals("2m", RunDetails(1, elapsedMs = 120_000).render().substringAfter("1 model call · "))
    }

    @Test fun theRowCountsRequestsWhenTheRunKeptThatCount() {
        // Requests and returned calls are different numbers for the same run: a retried attempt, a
        // compaction, the plan and the critic are requests that do not each land as a call. The ceiling
        // sentence talks about requests, so the row does too.
        val details = RunDetails(calls = 4, requests = 6, inputTokens = 10, outputTokens = 5)
        assertEquals("6 model requests · 10 in / 5 out", details.render())
    }

    @Test fun aRunTheRuntimeAnsweredItselfSaysNoModelCall() {
        // Zero here is the design, not a run that kept no count, so the row says it in words.
        assertEquals("no model call · 38s", RunDetails(calls = 0, elapsedMs = 38_000, localOnly = true).render())
        assertEquals("no model call", RunDetails(calls = 0, localOnly = true).render())
    }

    @Test fun aRunWithoutARequestCountFallsBackToCalls() {
        assertEquals("4 model calls", RunDetails(calls = 4).render())
    }

    @Test fun anAnswerPublishedWithoutItsFactCheckSaysSoInTheRow() {
        val details = RunDetails(calls = 3, requests = 3, ending = "completed, unverified", factCheckSkipped = true)
        assertTrue(details.render(), details.render().endsWith("· completed, unverified · fact-check skipped at the ceiling"))
    }

    @Test fun aRunThatCouldNotRecordItsCallsMarksTheCountsAsIncomplete() {
        // Zero that means "we do not know" is the same lie as a success tick that means nothing, so the
        // number carries the marker rather than standing alone.
        val details = RunDetails(calls = 2, requests = 3, countsIncomplete = true)
        assertEquals("3 model requests (incomplete)", details.render())
        assertEquals("2 model calls (incomplete)", RunDetails(calls = 2, countsIncomplete = true).render())
    }

    @Test fun aCheckedAnswerSaysNothingAboutAFactCheck() {
        val details = RunDetails(calls = 3, requests = 3, ending = "completed")
        assertFalse(details.render(), details.render().contains("fact-check"))
    }

    @Test fun aRunWithNoTokensDoesNotInventThem() {
        assertEquals("3 model calls · 5s", RunDetails(3, elapsedMs = 5_000).render())
    }

    @Test fun aVerifiedCompletionSaysSo() {
        assertEquals("completed", RunDetails.endingOf(report(FinishStatus.COMPLETED, true), protocolOnly = false))
    }

    @Test fun aCompletionTheRuntimeDidNotVerifyIsNotCalledCompleted() {
        assertEquals("completed, unverified", RunDetails.endingOf(report(FinishStatus.COMPLETED, false), protocolOnly = false))
    }

    @Test fun everyOtherEndingIsNamedAsTheReportNamesIt() {
        assertEquals("failed", RunDetails.endingOf(report(FinishStatus.FAILED, false), protocolOnly = false))
        assertEquals("blocked", RunDetails.endingOf(report(FinishStatus.BLOCKED, false), protocolOnly = false))
        assertEquals("awaiting approval", RunDetails.endingOf(report(FinishStatus.AWAITING_APPROVAL, false), protocolOnly = false))
        assertEquals("incomplete", RunDetails.endingOf(report(FinishStatus.INCOMPLETE, false), protocolOnly = false))
    }

    @Test fun aRunWithNoFinishReportClaimsNoEnding() {
        assertEquals("", RunDetails.endingOf(null, protocolOnly = false))
    }

    @Test fun aProtocolOnlyRunSaysItProducedNoAnswer() {
        assertEquals("no answer produced", RunDetails.endingOf(null, protocolOnly = true))
    }

    @Test fun theTotalsCountCallsSumTheirTokensAndKeepTheLargest() {
        val totals = RunTotals()
        totals.add(inputTokens = 900, outputTokens = 100, estimated = false)
        totals.add(inputTokens = 4_900, outputTokens = 512, estimated = false)
        totals.add(inputTokens = 1_200, outputTokens = 80, estimated = true)
        val details = totals.details(elapsedMs = 30_000, ending = "completed", resumed = false)
        assertEquals(3, details.calls)
        assertEquals(7_000, details.inputTokens)
        assertEquals(692, details.outputTokens)
        assertEquals(5_412, details.maxCallTokens)
        assertTrue(details.estimated)
    }

    @Test fun aRunThatMadeNoModelCallSaysNothingAboutCalls() {
        val totals = RunTotals()
        totals.add(500, 500, estimated = true)
        totals.reset()
        val details = totals.details(elapsedMs = 1_000, ending = "", resumed = false)
        assertEquals(0, details.calls)
        assertEquals(0, details.tokens)
        assertFalse(details.estimated)
        // "0 model calls" would read as a measured fact about a run that had none to make.
        assertEquals("1s", details.render())
        assertFalse(details.render().contains("model call"))
    }

    @Test fun bothTokenFiguresCarryTheTildeWhenTheTotalIsEstimated() {
        val details = RunDetails(calls = 1, inputTokens = 900, outputTokens = 300, estimated = true)
        assertTrue(details.render(), details.render().contains("~900 in / ~300 out"))
    }

    @Test fun aPersistedMessageCarriesTheRowBack() {
        val message = com.omnidev.workspace.data.model.ChatMessage(
            role = com.omnidev.workspace.data.model.MessageRole.ASSISTANT,
            content = "answer",
            runDetails = RunDetails(calls = 7, inputTokens = 38_900, outputTokens = 2_303,
                maxCallTokens = 5_412, elapsedMs = 252_000, ending = "completed", estimated = true, resumed = true)
        )
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val decoded = json.decodeFromString<com.omnidev.workspace.data.model.ChatMessage>(
            json.encodeToString(com.omnidev.workspace.data.model.ChatMessage.serializer(), message)
        )
        assertEquals(message.runDetails, decoded.runDetails)
        assertEquals("7 model calls (resumed segment) · ~38,900 in / ~2,303 out · max call 5,412 · 4m 12s · completed",
            decoded.runDetails?.render())
    }

    @Test fun aNegativeElapsedIsNotReported() {
        val totals = RunTotals()
        assertEquals(0L, totals.details(elapsedMs = -50, ending = "", resumed = false).elapsedMs)
    }
}
