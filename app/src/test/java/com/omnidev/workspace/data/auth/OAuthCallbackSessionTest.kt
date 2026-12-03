package com.omnidev.workspace.data.auth

import java.net.URI
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OAuthCallbackSessionTest {
    private val session = OAuthCallbackSession()

    @Test
    fun onlyLatestAuthorizationIsAcceptedAndOnlyOnce() = runTest {
        val first = callbackFor(session.begin("client", 1000L))
        val second = callbackFor(session.begin("client", 1001L))

        assertNull(session.accept(first, 1002L))
        assertEquals("example-code", session.accept(second, 1002L)?.exchangeOnce({ 1002L }) { code, _ -> code })
        assertNull(session.accept(second, 1003L))
    }

    @Test
    fun cancellationAndExpiryRejectCallbacks() {
        val cancelled = callbackFor(session.begin("client", 1000L))
        session.cancel()
        assertNull(session.accept(cancelled, 1001L))

        val expired = callbackFor(session.begin("client", 2000L))
        assertNull(session.accept(expired, 302000L))
    }

    @Test
    fun matchingProviderDenialConsumesThePendingAuthorization() {
        val callback = callbackFor(session.begin("client", 1000L))
        val denial = callback.replace("code=example-code", "error=access_denied") +
            "&error_description=Access+denied.&error_uri=%2Fdocs%23access-denied"

        assertNull(session.accept(denial, 1001L))
        assertNull(session.accept(callback, 1002L))
    }

    @Test
    fun staleAndAmbiguousDenialsLeaveTheCurrentAuthorizationPending() = runTest {
        val stale = callbackFor(session.begin("client", 1000L))
        val current = callbackFor(session.begin("client", 1001L))
        val denial = current.replace("code=example-code", "error=access_denied")
        val rejected = listOf(
            stale.replace("code=example-code", "error=access_denied"),
            denial.replace("/callback?", "/other?"),
            "$denial&code=ambiguous",
            "$denial&error_description=malformed%00",
            "$denial&state=duplicate",
            denial.replace("access_denied", "unknown_error")
        )
        rejected.forEach { assertNull(session.accept(it, 1002L)) }

        assertEquals("example-code", session.accept(current, 1003L)?.exchangeOnce({ 1003L }) { code, _ -> code })
    }

    @Test
    fun expiredAuthorizationCannotBeAcceptedAfterClockMovesBack() {
        val expired = callbackFor(session.begin("client", 2000L))
        assertNull(session.accept(expired, 302000L))
        assertNull(session.accept(expired, 301999L))
    }

    @Test
    fun cancellationRevokesAcceptedCodeBeforeExchange() = runTest {
        val callback = callbackFor(session.begin("client", 1000L))
        val accepted = requireNotNull(session.accept(callback, 1001L))

        session.cancel()

        assertNull(accepted.exchangeOnce({ 1002L }) { _, _ -> error("Exchange must not start") })
    }

    @Test
    fun newAuthorizationRevokesAcceptedCodeBeforeExchange() = runTest {
        val callback = callbackFor(session.begin("client", 1000L))
        val accepted = requireNotNull(session.accept(callback, 1001L))

        val replacement = callbackFor(session.begin("client", 1002L))

        assertNull(accepted.exchangeOnce({ 1003L }) { _, _ -> error("Exchange must not start") })
        assertEquals("example-code", session.accept(replacement, 1003L)?.exchangeOnce({ 1003L }) { code, _ -> code })
    }

    @Test
    fun cancellationAndReplacementDiscardAnExchangeAlreadyInFlight() = runTest {
        for (replace in listOf(false, true)) {
            val callback = callbackFor(session.begin("client", 1000L))
            val accepted = requireNotNull(session.accept(callback, 1001L))
            val started = CompletableDeferred<Unit>()
            val allowResponse = CompletableDeferred<Unit>()
            val result = async {
                accepted.exchangeOnce({ 1002L }) { _, _ ->
                    started.complete(Unit)
                    allowResponse.await()
                    "fixture-response"
                }
            }
            started.await()
            assertNull(accepted.exchangeOnce({ 1002L }) { _, _ -> error("Second exchange must not start") })
            val replacement = if (replace) callbackFor(session.begin("client", 1003L)) else null
            if (!replace) session.cancel()
            allowResponse.complete(Unit)
            assertNull(result.await())
            if (replacement != null) {
                assertEquals("fixture-response", session.accept(replacement, 1004L)?.exchangeOnce({ 1004L }) { _, _ ->
                    "fixture-response"
                })
            }
        }
    }

    @Test
    fun responseBeyondPkceDeadlineOrAfterClockRollbackIsDiscarded() = runTest {
        for (finishedAtMillis in listOf(301000L, 1001L)) {
            val callback = callbackFor(session.begin("client", 1000L))
            val accepted = requireNotNull(session.accept(callback, 1001L))
            val started = CompletableDeferred<Unit>()
            val allowResponse = CompletableDeferred<Unit>()
            var nowMillis = 1002L
            val result = async {
                accepted.exchangeOnce({ nowMillis }) { _, _ ->
                    started.complete(Unit)
                    allowResponse.await()
                    "fixture-response"
                }
            }
            started.await()
            nowMillis = finishedAtMillis
            allowResponse.complete(Unit)

            assertNull(result.await())
            assertNull(accepted.exchangeOnce({ 1003L }) { _, _ -> error("Exchange cannot be retried") })
        }
    }

    @Test
    fun cancelledCoroutineCannotPublishAResponseFromAProviderThatReturnsAnyway() = runTest {
        val callback = callbackFor(session.begin("client", 1000L))
        val accepted = requireNotNull(session.accept(callback, 1001L))
        var delivered: String? = null
        val caller = launch {
            delivered = accepted.exchangeOnce({ 1002L }) { _, _ ->
                currentCoroutineContext().cancel()
                "fixture-response"
            }
        }
        caller.join()
        assertNull(delivered)
        assertNull(accepted.exchangeOnce({ 1003L }) { _, _ -> error("Second exchange must not start") })
    }

    private fun callbackFor(url: String): String {
        val state = URI(url).rawQuery.split('&').single { it.startsWith("state=") }
        return OAuthManager.CALLBACK_URI + "?code=example-code&" + state
    }
}
