package com.omnidev.workspace.data.auth

import android.accounts.Account
import android.content.Context
import android.util.AtomicFile
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.omnidev.workspace.data.tools.CalendarCreatePolicy
import com.omnidev.workspace.data.tools.CalendarDeletePolicy
import com.omnidev.workspace.data.tools.CalendarReadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.net.ProtocolException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class CalendarPermission(val scope: String, val fileName: String, val label: String) {
    READ("https://www.googleapis.com/auth/calendar.events.owned.readonly", "omni-calendar-grant-v1", "Read upcoming events"),
    CREATE("https://www.googleapis.com/auth/calendar.events.owned", "omni-calendar-create-grant-v1", "Create private events"),
    DELETE("https://www.googleapis.com/auth/calendar.events.owned", "omni-calendar-delete-grant-v1", "Delete private events")
}

/** Independent local grants. Stored values are only a hash of the account and a version (no tokens/events). */
internal class CalendarAccess(context: Context, private val permission: CalendarPermission = CalendarPermission.READ) {
    internal class UnverifiedCreate(val eventId: String) : IllegalStateException()
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)
    private val localGrant = AtomicFile(File(app.noBackupFilesDir, permission.fileName))

    fun enabled(): Boolean = readGrant() != null

    fun disconnect(): Boolean = synchronized(grantLock) {
        localGrant.delete()
        !localGrant.baseFile.exists() && readGrant() == null
    }

    suspend fun authorize(email: String): AuthorizationResult {
        require(CalendarReadPolicy.address(email) == email)
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(listOf(Scope(permission.scope), Scope(EMAIL_SCOPE)))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitCalendarResult()
    }

    suspend fun connect(email: String, result: AuthorizationResult) {
        require(CalendarReadPolicy.address(email) == email)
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

    suspend fun upcoming(email: String): String {
        check(permission == CalendarPermission.READ)
        val initial = grantFor(email)
        fun requireCurrentGrant() {
            check(readGrant() == initial) { "Calendar access changed." }
        }
        requireCurrentGrant()
        val result = authorize(email)
        requireCurrentGrant()
        val token = verifiedToken(email, result, ::requireCurrentGrant)
        val events = get(CalendarReadPolicy.eventsUrl(System.currentTimeMillis()), token, ::requireCurrentGrant)
        requireCurrentGrant()
        return CalendarReadPolicy.render(events)
    }

    suspend fun createGrantVersion(email: String): String = withContext(Dispatchers.IO) {
        check(permission == CalendarPermission.CREATE)
        grantFor(email)
    }

    suspend fun create(event: CalendarCreatePolicy.Event, expectedGrant: String): String {
        check(permission == CalendarPermission.CREATE)
        fun requireCurrentGrant() {
            check(grantFor(event.account) == expectedGrant) { "Calendar create access changed." }
        }
        requireCurrentGrant()
        val result = authorize(event.account)
        requireCurrentGrant()
        val token = verifiedToken(event.account, result, ::requireCurrentGrant)
        val eventId = UUID.randomUUID().toString().replace("-", "")
        val request = Request.Builder().url(CalendarCreatePolicy.URL).header("Authorization", "Bearer $token")
            .post(CalendarCreatePolicy.payload(event, eventId).toString().toRequestBody("application/json".toMediaType()))
            .build()
        return withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            requireCurrentGrant()
            try {
                val receipt = execute(request)
                if (!CalendarCreatePolicy.confirmed(event, eventId, receipt)) throw UnverifiedCreate(eventId)
                eventId
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A missing or mismatched receipt doesn't prove the server rejected the event.
                throw UnverifiedCreate(eventId)
            }
        }
    }

    suspend fun deleteGrantVersion(email: String): String = withContext(Dispatchers.IO) {
        check(permission == CalendarPermission.DELETE)
        grantFor(email)
    }

    suspend fun listDeletionTargets(account: String): String {
        check(permission == CalendarPermission.DELETE)
        val initial = deleteGrantVersion(account)
        fun checkCurrent() = check(grantFor(account) == initial) { "Calendar delete access changed." }
        val result = authorize(account)
        checkCurrent()
        val token = verifiedToken(account, result, ::checkCurrent)
        val payload = get(CalendarDeletePolicy.listingUrl(System.currentTimeMillis()).toString(), token, ::checkCurrent)
        checkCurrent()
        return CalendarDeletePolicy.targets(account, payload)
    }

    suspend fun inspectDelete(target: CalendarDeletePolicy.Target, expectedGrant: String): CalendarDeletePolicy.Snapshot? {
        check(permission == CalendarPermission.DELETE)
        fun requireCurrentGrant() = check(grantFor(target.account) == expectedGrant) { "Calendar delete access changed." }
        requireCurrentGrant()
        val result = authorize(target.account)
        requireCurrentGrant()
        val token = verifiedToken(target.account, result, ::requireCurrentGrant)
        val url = CalendarDeletePolicy.url(target, deleting = false).toString()
        val resource = get(url, token, ::requireCurrentGrant)
        return CalendarDeletePolicy.inspect(target, resource)
    }

    suspend fun delete(snapshot: CalendarDeletePolicy.Snapshot, expectedGrant: String): CalendarDeletePolicy.Result {
        check(permission == CalendarPermission.DELETE)
        val account = snapshot.target.account
        fun requireCurrentGrant() = check(grantFor(account) == expectedGrant) { "Calendar delete access changed." }
        requireCurrentGrant()
        val result = authorize(account)
        requireCurrentGrant()
        val token = verifiedToken(account, result, ::requireCurrentGrant)
        val request = Request.Builder().url(CalendarDeletePolicy.url(snapshot.target, deleting = true))
            .header("Authorization", "Bearer $token").header("If-Match", snapshot.etag)
            .tag(DeleteDispatch::class.java, DeleteDispatch(::requireCurrentGrant))
            .delete().build()
        return withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            requireCurrentGrant()
            try {
                http.newCall(request).execute().use { response -> CalendarDeletePolicy.response(response.code) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CalendarDeletePolicy.Result.UNKNOWN
            }
        }
    }

    private class DeleteDispatch(val verifyGrant: () -> Unit) {
        val started = AtomicBoolean(false)
    }

    private fun grantFor(email: String): String {
        require(CalendarReadPolicy.address(email) == email)
        return readGrant()?.takeIf { it.startsWith(digest(email) + ":") }
            ?: error("Calendar access is off for the selected account.")
    }

    private suspend fun verifiedToken(
        email: String, result: AuthorizationResult, checkLocalGrant: () -> Unit
    ): String {
        val token = result.accessToken
        val granted = result.grantedScopes
        val accepted = if (permission == CalendarPermission.READ) {
            granted.containsAll(listOf(permission.scope, EMAIL_SCOPE))
        } else {
            permission.scope in granted && (EMAIL_SCOPE in granted || "email" in granted) &&
                granted.all { it in setOf(permission.scope, EMAIL_SCOPE, "email", "openid") }
        }
        check(!result.hasResolution() && !token.isNullOrBlank() && accepted) {
            "Google did not grant the selected Calendar permission."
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
        private const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
        private const val RESPONSE_LIMIT = 128_000L
        private val grantLock = Any()
        private val grantPattern = Regex("[a-f0-9]{64}:[a-f0-9-]{36}")
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                request.tag(DeleteDispatch::class.java)?.let { attempt ->
                    if (!attempt.started.compareAndSet(false, true)) throw ProtocolException("No DELETE replay.")
                    attempt.verifyGrant()
                }
                chain.proceed(request)
            }.build()

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        private suspend fun get(url: String, token: String, beforeRequest: () -> Unit): JSONObject =
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
                beforeRequest()
                execute(request).also { beforeRequest() }
            }

        private fun execute(request: Request): JSONObject = http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Google API rejected the Calendar request." }
            val body = response.peekBody(RESPONSE_LIMIT + 1)
            check(body.contentLength() <= RESPONSE_LIMIT) { "Calendar response is too large." }
            JSONObject(body.string())
        }
    }
}

private suspend fun <T> Task<T>.awaitCalendarResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        when {
            task.isCanceled -> continuation.cancel()
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
