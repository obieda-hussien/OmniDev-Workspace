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
import com.omnidev.workspace.data.tools.ContactsUpdatePolicy
import com.omnidev.workspace.data.tools.ContactsCreateOutcome
import com.omnidev.workspace.data.tools.ContactsCreatePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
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
internal enum class ContactsPermission(val scope: String, val grantFile: String, val label: String) {
    READ("https://www.googleapis.com/auth/contacts.readonly", "omni-contacts-grant-v1", "Search saved contacts"),
    CREATE("https://www.googleapis.com/auth/contacts", "omni-contacts-create-grant-v1", "Create or update contacts")
}

internal class ContactsAccess(context: Context, private val permission: ContactsPermission = ContactsPermission.READ) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)
    private val localGrant = AtomicFile(File(app.noBackupFilesDir, permission.grantFile))

    fun enabled(): Boolean = readGrant() != null

    fun disconnect(): Boolean = synchronized(grantLock) {
        localGrant.delete()
        !localGrant.baseFile.exists() && readGrant() == null
    }

    suspend fun authorize(email: String): AuthorizationResult {
        require(ContactsReadPolicy.address(email) == email)
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(listOf(Scope(permission.scope), Scope(EMAIL_SCOPE)))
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
        check(permission == ContactsPermission.READ)
        require(ContactsReadPolicy.address(email) == email)
        val queryUrl = ContactsReadPolicy.searchUrl(query)
        require(query.isNotEmpty())
        val initial = grantVersion(email)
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

    fun createGrantVersion(email: String): String {
        check(permission == ContactsPermission.CREATE)
        return grantVersion(email)
    }

    private fun grantVersion(email: String): String = readGrant()?.takeIf { it.startsWith(digest(email) + ":") }
        ?: error("Contacts access is off for the selected account.")

    suspend fun create(draft: ContactsCreatePolicy.Draft, expectedGrant: String): ContactsCreateOutcome {
        check(permission == ContactsPermission.CREATE)
        if (!createMutex.tryLock()) return ContactsCreateOutcome.UNVERIFIED
        try {
            fun requireCurrentGrant() {
                check(grantVersion(draft.account) == expectedGrant) { "Contacts access changed." }
            }
            requireCurrentGrant()
            val result = authorize(draft.account)
            val token = verifiedToken(draft.account, result, ::requireCurrentGrant)
            // Google's contacts search is cache-backed. Never return its unrequested results.
            get(ContactsCreatePolicy.duplicateUrl(""), token, ::requireCurrentGrant, discardBody = true)
            delay(5_000)
            val found = get(ContactsCreatePolicy.duplicateUrl(draft.email), token, ::requireCurrentGrant)
            if (!ContactsCreatePolicy.clearToCreate(found, draft)) return ContactsCreateOutcome.DUPLICATE_OR_INCONCLUSIVE
            return withContext(Dispatchers.IO) {
                val request = Request.Builder().url(ContactsCreatePolicy.endpoint)
                    .header("Authorization", "Bearer $token")
                    .post(oneShot(ContactsCreatePolicy.payload(draft))).build()
                currentCoroutineContext().ensureActive()
                requireCurrentGrant()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext ContactsCreateOutcome.UNVERIFIED
                    val answer = response.peekBody(RESPONSE_LIMIT + 1)
                    if (answer.contentLength() <= RESPONSE_LIMIT &&
                        ContactsCreatePolicy.confirmed(JSONObject(answer.string()), draft)) {
                        ContactsCreateOutcome.CONFIRMED
                    } else ContactsCreateOutcome.UNVERIFIED
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return ContactsCreateOutcome.UNVERIFIED
        } finally {
            createMutex.unlock()
        }
    }

    suspend fun inspect(update: ContactsUpdatePolicy.Update, expectedGrant: String): ContactsUpdatePolicy.Snapshot? {
        check(permission == ContactsPermission.CREATE)
        val account = update.draft.account
        fun checkGrant() { check(grantVersion(account) == expectedGrant) { "Contacts access changed." } }
        checkGrant()
        val token = verifiedToken(account, authorize(account), ::checkGrant)
        val person = get(ContactsUpdatePolicy.getUrl(update.resourceName), token, ::checkGrant)
        return ContactsUpdatePolicy.snapshot(person, update.resourceName)
    }

    suspend fun update(
        update: ContactsUpdatePolicy.Update, before: ContactsUpdatePolicy.Snapshot, expectedGrant: String
    ): ContactsCreateOutcome {
        check(permission == ContactsPermission.CREATE && before.resourceName == update.resourceName)
        if (!createMutex.tryLock()) return ContactsCreateOutcome.UNVERIFIED
        try {
            val account = update.draft.account
            fun checkGrant() { check(grantVersion(account) == expectedGrant) { "Contacts access changed." } }
            checkGrant()
            val token = verifiedToken(account, authorize(account), ::checkGrant)
            if (before.email != update.draft.email) {
                get(ContactsCreatePolicy.duplicateUrl(""), token, ::checkGrant, discardBody = true)
                delay(5_000)
                val found = get(ContactsCreatePolicy.duplicateUrl(update.draft.email), token, ::checkGrant)
                if (!ContactsCreatePolicy.clearToCreate(found, update.draft)) return ContactsCreateOutcome.DUPLICATE_OR_INCONCLUSIVE
            }
            return withContext(Dispatchers.IO) {
                val request = Request.Builder().url(ContactsUpdatePolicy.updateUrl(update.resourceName))
                    .header("Authorization", "Bearer $token")
                    .patch(oneShot(ContactsUpdatePolicy.payload(update, before))).build()
                currentCoroutineContext().ensureActive()
                checkGrant()
                http.newCall(request).execute().use { response ->
                    // The provider rejects a stale CONTACT source etag rather than overwriting it.
                    if (!response.isSuccessful) return@withContext ContactsCreateOutcome.UNVERIFIED
                    val answer = response.peekBody(RESPONSE_LIMIT + 1)
                    if (answer.contentLength() <= RESPONSE_LIMIT &&
                        ContactsUpdatePolicy.confirmed(JSONObject(answer.string()), update, before)) {
                        ContactsCreateOutcome.CONFIRMED
                    } else ContactsCreateOutcome.UNVERIFIED
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return ContactsCreateOutcome.UNVERIFIED
        } finally {
            createMutex.unlock()
        }
    }

    private suspend fun verifiedToken(
        email: String, result: AuthorizationResult, checkLocalGrant: () -> Unit
    ): String {
        val token = result.accessToken
        val scopes = result.grantedScopes
        val correctScope = if (permission == ContactsPermission.READ) {
            scopes.containsAll(listOf(permission.scope, EMAIL_SCOPE))
        } else {
            permission.scope in scopes && (EMAIL_SCOPE in scopes || "email" in scopes) &&
                scopes.all { it in setOf(permission.scope, EMAIL_SCOPE, "email", "openid") }
        }
        check(!result.hasResolution() && !token.isNullOrBlank() && correctScope) {
            "Google did not grant the selected Contacts permission."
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
        private val createMutex = Mutex()
        private const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
        private const val RESPONSE_LIMIT = 128_000L
        private val grantLock = Any()
        private val grantPattern = Regex("[a-f0-9]{64}:[a-f0-9-]{36}")
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

        private fun oneShot(payload: JSONObject): RequestBody {
            val bytes = payload.toString().toRequestBody("application/json".toMediaType())
            return object : RequestBody() {
                override fun contentType() = bytes.contentType()
                override fun contentLength() = bytes.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = bytes.writeTo(sink)
            }
        }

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
