package com.omnidev.workspace.data.auth

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URI
import java.util.concurrent.atomic.AtomicReference
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Strict callback validation for a future PKCE OAuth integration.
 * No browser launch, token exchange, storage or legacy OAuth re-enablement occurs here.
 */
internal object OAuthCallbackValidator {
    internal sealed interface Callback
    internal data object Denied : Callback

    internal class VerifiedCode(
        code: String,
        verifier: String,
        private val acceptedAtMillis: Long,
        private val expiresAtMillis: Long
    ) : Callback {
        private sealed interface ExchangeState
        private class Credentials(val code: String, val verifier: String) : ExchangeState
        private object InFlight : ExchangeState
        private val pending = AtomicReference<ExchangeState?>(Credentials(code, verifier))

        /** Claims credentials once and returns a response within the PKCE lifetime. Use the callback clock. */
        suspend fun <T : Any> exchangeOnce(nowMillis: () -> Long, exchange: suspend (String, String) -> T): T? {
            val credentials = pending.get() as? Credentials ?: return null
            val startedAtMillis = nowMillis()
            if (startedAtMillis < acceptedAtMillis || startedAtMillis >= expiresAtMillis) {
                pending.compareAndSet(credentials, null)
                return null
            }
            if (!pending.compareAndSet(credentials, InFlight)) return null
            return try {
                currentCoroutineContext().ensureActive()
                val result = exchange(credentials.code, credentials.verifier)
                currentCoroutineContext().ensureActive()
                val finishedAtMillis = nowMillis()
                if (finishedAtMillis < startedAtMillis || finishedAtMillis >= expiresAtMillis) return null
                result.takeIf { pending.compareAndSet(InFlight, null) }
            } finally {
                pending.compareAndSet(InFlight, null)
            }
        }

        internal fun revoke() {
            pending.set(null)
        }

        override fun toString(): String = "VerifiedCode(redacted)"
    }

    fun verify(
        callback: String,
        expectedRedirect: String,
        transaction: OAuthPkceTransaction,
        nowMillis: Long
    ): Callback? {
        // Bound attacker-controlled URI text before parsing or splitting. The query has
        // a separate 4096-character limit below; the redirect itself must stay small.
        if (callback.length > 8192 || expectedRedirect.length > 2048) return null
        if (callback.any { Character.isISOControl(it) } ||
            expectedRedirect.any { Character.isISOControl(it) }) return null
        val expected = runCatching { URI(expectedRedirect) }.getOrNull() ?: return null
        val actual = runCatching { URI(callback) }.getOrNull() ?: return null
        // Exact redirect binding. No fragment, user-info, alternate port, path or authority.
        if (expected.fragment != null || expected.rawQuery != null ||
            expected.userInfo != null || expected.scheme.isNullOrBlank() ||
            expected.rawAuthority.isNullOrBlank() || expected.rawPath.isNullOrBlank()
        ) return null
        if (actual.scheme != expected.scheme || actual.rawAuthority != expected.rawAuthority ||
            actual.rawPath != expected.rawPath || actual.rawFragment != null ||
            actual.rawUserInfo != null || actual.isOpaque
        ) return null
        val query = actual.rawQuery ?: return null
        if (query.isEmpty() || query.length > 4096) return null
        val fields = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty() || pair.count { it == '=' } != 1) return null
            val parts = pair.split('=', limit = 2)
            val key = decode(parts[0]) ?: return null
            if (key !in CALLBACK_FIELDS) return null
            val value = decode(parts[1], allowFormSpace = key == "error_description") ?: return null
            if (value.isEmpty() || value.any { Character.isISOControl(it) } || fields.put(key, value) != null) return null
        }
        val state = fields["state"] ?: return null
        val code = fields["code"]
        if (code == null) {
            if (fields["error"] != "access_denied") return null
            // The transaction must belong to this exact callback before dropping its verifier.
            transaction.consumeVerifier(state, nowMillis) ?: return null
            return Denied
        }
        if (fields.size != 2 || code.length > 2048 || code.any { it.isWhitespace() }) return null
        val verifier = transaction.consumeVerifier(state, nowMillis) ?: return null
        return VerifiedCode(code, verifier, nowMillis, transaction.expiresAtMillis)
    }

    private val CALLBACK_FIELDS = setOf("code", "state", "error", "error_description", "error_uri")

    private fun decode(value: String, allowFormSpace: Boolean = false): String? {
        // URLDecoder silently replaces malformed UTF-8. OAuth callbacks must fail closed
        // instead of accepting multiple byte representations of the same parameter.
        val bytes = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val char = value[i]
            when {
                char == '%' -> {
                    if (i + 2 >= value.length || !value[i + 1].isHexDigit() ||
                        !value[i + 2].isHexDigit()) return null
                    val octet = (Character.digit(value[i + 1], 16) shl 4) or
                        Character.digit(value[i + 2], 16)
                    bytes.write(octet)
                    i += 3
                }
                char == '+' && allowFormSpace -> {
                    bytes.write(' '.code)
                    i++
                }
                char == '+' || char.code > 0x7f -> return null
                else -> {
                    bytes.write(char.code)
                    i++
                }
            }
        }
        return runCatching {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        }.getOrNull()
    }

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}
