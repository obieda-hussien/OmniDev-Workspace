package com.omnidev.workspace.data.auth

import android.accounts.Account
import android.content.Context
import android.util.AtomicFile
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.omnidev.workspace.data.tools.ContactsReadPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A Contacts-specific local grant. Never stores OAuth credentials or contact contents. */
internal class ContactsAccess(context: Context) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)
    private val localGrant = AtomicFile(File(app.noBackupFilesDir, "omni-contacts-grant-v1"))

    fun enabled(): Boolean = readGrant() != null

    fun disconnect(): Boolean = synchronized(grantLock) {
        localGrant.delete()
        !localGrant.baseFile.exists() && readGrant() == null
    }

    suspend fun authorize(email: String): AuthorizationResult {
        require(ContactsReadPolicy.address(email) == email)
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(listOf(Scope(READ), Scope(EMAIL_SCOPE)))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitContactsResult()
    }

    suspend fun connect(email: String, result: AuthorizationResult) {
        require(ContactsReadPolicy.address(email) == email)
        verifiedToken(email, result) {}
        synchronized(grantLock) {
            val output = localGrant.startWrite()
            try {
                output.write((digest(email) + ":" + UUID.randomUUID()).toByteArray(StandardCharsets.UTF_8))
                localGrant.finishWrite(output)
            } catch (failure: Exception) {
                localGrant.failWrite(output)
                throw failure
            }
        }
    }

    suspend fun search(email: String, query: String): String {
        require(ContactsReadPolicy.address(email) == email)
        val queryUrl = ContactsReadPolicy.searchUrl(query)
        require(query.isNotEmpty())
        val initial = readGrant()?.takeIf { it.startsWith(digest(email) + ":") }
            ?: error("Contacts access is off for the selected account.")
        fun requireCurrentGrant() {
            check(readGrant() == initial) { "Contacts access changed." }
        }
        requireCurrentGrant()
        val result = authorize(email)
        requireCurrentGrant()
        val token = verifiedToken(email, result, ::requireCurrentGrant)
        // Google requires an empty-query warmup; never render, parse, or store its response.
        get(ContactsReadPolicy.searchUrl(""), token, ::requireCurrentGrant, discardBody = true)
        delay(5_000)
        val contacts = get(queryUrl, token, ::requireCurrentGrant)
        val rendered = ContactsReadPolicy.render(contacts)
        requireCurrentGrant()
        return rendered
    }

    private suspend fun verifiedToken(
        email: String, result: AuthorizationResult, checkLocalGrant: () -> Unit
    ): String {
        val token = result.accessToken
        check(!result.hasResolution() && !token.isNullOrBlank() &&
            result.grantedScopes.containsAll(listOf(READ, EMAIL_SCOPE))) {
            "Google did not grant the selected Contacts read permission."
        }
        val identity = get("https://openidconnect.googleapis.com/v1/userinfo", token, checkLocalGrant)
        check(identity.optBoolean("email_verified") && identity.optString("email").equals(email, true)) {
            "Google did not verify the selected account."
        }
        return token
    }

    private fun readGrant(): String? = synchronized(grantLock) {
        try {
            localGrant.openRead().use { stream ->
                val buffer = ByteArray(101)
                DataInputStream(stream).readFully(buffer)
                if (stream.read() != -1) null
                else String(buffer, StandardCharsets.UTF_8).takeIf(grantPattern::matches)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val READ = "https://www.googleapis.com/auth/contacts.readonly"
        private const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
        private const val RESPONSE_LIMIT = 128_000L
        private val grantLock = Any()
        private val grantPattern = Regex("[a-f0-9]{64}:[a-f0-9-]{36}")
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        private suspend fun get(
            url: String, token: String, beforeRequest: () -> Unit, discardBody: Boolean = false
        ): JSONObject =
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
                beforeRequest()
                http.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Google API rejected the Contacts request." }
                    beforeRequest()
                    if (discardBody) return@withContext JSONObject()
                    val body = response.peekBody(RESPONSE_LIMIT + 1)
                    check(body.contentLength() <= RESPONSE_LIMIT) { "Contacts response is too large." }
                    JSONObject(body.string())
                }
            }
    }
}

private suspend fun <T> Task<T>.awaitContactsResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        when {
            task.isCanceled -> continuation.cancel()
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
