package com.omnidev.workspace.data.auth

import java.net.URI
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
        assertEquals("example-code", session.accept(second, 1002L)?.exchangeOnce(1002L) { code, _ -> code })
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

        assertNull(accepted.exchangeOnce(1002L) { _, _ -> error("Exchange must not start") })
    }

    @Test
    fun newAuthorizationRevokesAcceptedCodeBeforeExchange() = runTest {
        val callback = callbackFor(session.begin("client", 1000L))
        val accepted = requireNotNull(session.accept(callback, 1001L))

        val replacement = callbackFor(session.begin("client", 1002L))

        assertNull(accepted.exchangeOnce(1003L) { _, _ -> error("Exchange must not start") })
        assertEquals("example-code", session.accept(replacement, 1003L)?.exchangeOnce(1003L) { code, _ -> code })
    }

    private fun callbackFor(url: String): String {
        val state = URI(url).rawQuery.split('&').single { it.startsWith("state=") }
        return OAuthManager.CALLBACK_URI + "?code=example-code&" + state
    }
}
