package com.omnidev.workspace.data.auth

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.test.runTest

class OAuthCallbackValidatorTest {
    private val redirect = "omnidev://oauth/callback"

    @Test fun validCallbackConsumesVerifierExactlyOnce() = runTest {
        val tx = OAuthPkceTransaction.create(1000L)
        val callback = "$redirect?code=abc123&state=${tx.state}"
        val verified = OAuthCallbackValidator.verify(callback, redirect, tx, 1001L) as? OAuthCallbackValidator.VerifiedCode
        assertNotNull(verified)
        val accepted = checkNotNull(verified)
        assertEquals("abc123", accepted.exchangeOnce({ 1001L }) { code, _ -> code })
        assertNull(accepted.exchangeOnce<String>({ 1001L }) { _, _ -> error("Second exchange must not run") })
        assertEquals("VerifiedCode(redacted)", accepted.toString())
        assertNull(OAuthCallbackValidator.verify(callback, redirect, tx, 1002L))
    }

    @Test fun failedExchangeStillConsumesCredentials() = runTest {
        val tx = OAuthPkceTransaction.create(1000L)
        val callback = "$redirect?code=abc123&state=${tx.state}"
        val accepted = checkNotNull(OAuthCallbackValidator.verify(callback, redirect, tx, 1001L) as? OAuthCallbackValidator.VerifiedCode)
        val failed = runCatching {
            accepted.exchangeOnce<String>({ 1001L }) { _, _ -> throw java.io.IOException("fixture failure") }
        }

        assertTrue(failed.exceptionOrNull() is java.io.IOException)
        assertNull(accepted.exchangeOnce({ 1001L }) { _, _ -> "unexpected retry" })
    }

    @Test fun verifiedCredentialsExpireAtTheOriginalTransactionDeadline() = runTest {
        val tx = OAuthPkceTransaction.create(1000L, lifetimeMillis = 10L)
        val callback = "$redirect?code=abc123&state=${tx.state}"
        val accepted = checkNotNull(OAuthCallbackValidator.verify(callback, redirect, tx, 1009L) as? OAuthCallbackValidator.VerifiedCode)

        assertNull(accepted.exchangeOnce({ 1010L }) { _, _ -> "unexpected exchange" })
        assertNull(accepted.exchangeOnce({ 1009L }) { _, _ -> "unexpected retry" })
    }

    @Test fun wrongStateDoesNotConsumeValidAuthorization() {
        val tx = OAuthPkceTransaction.create(1000L)
        assertNull(OAuthCallbackValidator.verify("$redirect?code=abc&state=wrong", redirect, tx, 1001L))
        assertNotNull(OAuthCallbackValidator.verify("$redirect?state=${tx.state}&code=abc", redirect, tx, 1001L))
    }

    @Test fun malformedAndAmbiguousCallbacksFailWithoutSpendingGrant() {
        val tx = OAuthPkceTransaction.create(1000L)
        val invalid = listOf(
            "omnidev://evil/callback?code=a&state=${tx.state}",
            "omnidev://oauth/other?code=a&state=${tx.state}",
            "omnidev://oauth:80/callback?code=a&state=${tx.state}",
            "$redirect?code=a&state=${tx.state}#fragment",
            "$redirect?code=a&code=b&state=${tx.state}",
            "$redirect?code=a&state=${tx.state}&error=access_denied",
            "$redirect?code=a&state=${tx.state}&",
            "$redirect?code=a&state=${tx.state}&state=bad",
            "$redirect?code=%GG&state=${tx.state}",
            "$redirect?code=%FF&state=${tx.state}",
            "$redirect?code=%C0%AF&state=${tx.state}",
            "$redirect?code=%E2%82&state=${tx.state}",
            "$redirect?code=%ED%A0%80&state=${tx.state}",
            "$redirect?code=%00&state=${tx.state}",
            "$redirect?co%64e=a&state=${tx.state}&code=b",
            "$redirect?code=a+b&state=${tx.state}",
            "$redirect?code=&state=${tx.state}",
            "$redirect?code=a&state=",
            "$redirect?code=a",
            "$redirect?code=a%0A&state=${tx.state}"
        )
        invalid.forEach { assertNull(it, OAuthCallbackValidator.verify(it, redirect, tx, 1001L)) }
        assertNotNull(OAuthCallbackValidator.verify("$redirect?code=valid&state=${tx.state}", redirect, tx, 1001L))
    }

    @Test fun oversizedAndControlCharacterUrisDoNotConsumeGrant() {
        val tx = OAuthPkceTransaction.create(1000L)
        val valid = "$redirect?code=valid&state=${tx.state}"
        val invalid = listOf(
            "$redirect?code=${"a".repeat(100_000)}&state=${tx.state}",
            "${"a".repeat(100_000)}$valid",
            "$redirect?code=a&state=${tx.state}\u0000",
            "$redirect?code=a&state=${tx.state}\n"
        )
        invalid.forEach { assertNull(OAuthCallbackValidator.verify(it, redirect, tx, 1001L)) }
        assertNull(OAuthCallbackValidator.verify(valid, redirect + "a".repeat(3000), tx, 1001L))
        assertNull(OAuthCallbackValidator.verify(valid, redirect + "\u0000", tx, 1001L))
        assertNotNull(OAuthCallbackValidator.verify(valid, redirect, tx, 1001L))
    }

    @Test fun expiredAndInvalidRedirectFailClosed() {
        val tx = OAuthPkceTransaction.create(1000L, 1L)
        val callback = "$redirect?code=a&state=${tx.state}"
        assertNull(OAuthCallbackValidator.verify(callback, "$redirect?code=x", tx, 1000L))
        assertNull(OAuthCallbackValidator.verify(callback, "not a uri", tx, 1000L))
        assertNull(OAuthCallbackValidator.verify(callback, redirect, tx, 1001L))
        assertNull(OAuthCallbackValidator.verify(callback, redirect, tx, 1000L))
    }
}
