package com.omnidev.workspace.data.auth

import android.accounts.Account
import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class GmailAccess(context: Context) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)
    private val grants by lazy {
        EncryptedSharedPreferences.create(app, "omnidev_gmail_accounts_v1",
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    fun accounts(): Map<String, Set<String>> =
        grants.all.keys.filter(::validAddress).sorted().associateWith(::permissions).filterValues { it.isNotEmpty() }

    fun permissions(email: String): Set<String> = grants.getStringSet(email, emptySet()).orEmpty()
        .filterTo(mutableSetOf(), ::validLocalPermission)

    fun disconnect(email: String): Boolean = synchronized(grantLock) {
        val update = grants.edit().remove(email)
        GmailTrashPolicy.Operation.entries.forEach { update.remove(generationKey(email, it)) }
        update.commit()
    }

    fun disableMutation(email: String, operation: GmailTrashPolicy.Operation): Boolean = synchronized(grantLock) {
        val remaining = permissions(email) - operation.grant
        grants.edit().putStringSet(email, remaining).remove(generationKey(email, operation)).commit()
    }

    private fun generationKey(email: String, operation: GmailTrashPolicy.Operation) = "${operation.grant}:$email"

    suspend fun authorize(email: String, scopes: Set<String>): AuthorizationResult {
        require(validAddress(email) && scopes.isNotEmpty() && scopes.all(::validLocalPermission))
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes((GmailTrashPolicy.oauthScopes(scopes) + EMAIL_SCOPE).map(::Scope))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitResult()
    }

    suspend fun connect(email: String, scopes: Set<String>, result: AuthorizationResult) {
        require(validAddress(email) && scopes.isNotEmpty() && scopes.all(::validLocalPermission))
        val requested = GmailTrashPolicy.oauthScopes(scopes)
        if (GmailTrashPolicy.MODIFY in requested &&
            !GmailTrashPolicy.acceptMutationScopes(result.grantedScopes, requested)) throw MutationPermissionRequired()
        verifiedToken(email, requested, result)
        synchronized(grantLock) {
            val update = grants.edit().putStringSet(email, scopes)
            GmailTrashPolicy.Operation.entries.forEach { operation ->
                val key = generationKey(email, operation)
                if (operation.grant in scopes) update.putString(key, UUID.randomUUID().toString())
                else update.remove(key)
            }
            check(update.commit())
        }
    }

    suspend fun token(email: String, scope: String): String {
        require(scope == READ || scope == SEND)
        check(scope in permissions(email)) { "Grant this permission under Linked accounts first." }
        val token = verifiedToken(email, setOf(scope), authorize(email, setOf(scope)))
        check(scope in permissions(email)) { "Account access changed. Connect it again in Settings." }
        return token
    }

    suspend fun <T> withMutation(
        email: String, operation: GmailTrashPolicy.Operation, block: suspend (MutationSession) -> T
    ): T = withContext(Dispatchers.IO) {
        val key = generationKey(email, operation)
        val generation = synchronized(grantLock) {
            if (operation.grant !in permissions(email)) throw MutationPermissionRequired()
            grants.getString(key, null) ?: throw MutationPermissionRequired()
        }
        val valid: () -> Unit = {
            synchronized(grantLock) {
                if (grants.getString(key, null) != generation || operation.grant !in permissions(email)) {
                    throw MutationPermissionRequired()
                }
            }
        }
        val result = authorize(email, setOf(operation.grant))
        valid()
        if (!GmailTrashPolicy.acceptMutationScopes(result.grantedScopes)) throw MutationPermissionRequired()
        val token = verifiedToken(email, setOf(GmailTrashPolicy.MODIFY), result)
        valid()
        block(MutationSession(operation, token, valid))
    }

    internal class MutationPermissionRequired : IllegalStateException()

    internal class MutationSession(
        private val operation: GmailTrashPolicy.Operation,
        private val token: String,
        private val valid: () -> Unit
    ) {
        suspend fun snapshot(id: String): JSONObject = withContext(Dispatchers.IO) {
            val url = messageUrl(id).addQueryParameter("format", "metadata")
                .addQueryParameter("fields", "id,historyId,internalDate,labelIds").build()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
            currentCoroutineContext().ensureActive()
            valid()
            mutationClient.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Gmail metadata request failed." }
                val body = response.peekBody(MUTATION_METADATA_LIMIT + 1)
                check(body.contentLength() <= MUTATION_METADATA_LIMIT)
                valid()
                JSONObject(body.string())
            }
        }

        suspend fun apply(id: String): Unit = withContext(Dispatchers.IO) {
            val url = messageUrl(id).addPathSegment(operation.endpoint)
                .addQueryParameter("fields", "id").build()
            val attempt = SingleMutationAttempt(valid)
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .tag(SingleMutationAttempt::class.java, attempt).post(ByteArray(0).toRequestBody()).build()
            currentCoroutineContext().ensureActive()
            valid()
            mutationClient.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Gmail mutation was not confirmed." }
            }
            // The POST response is not evidence by itself. The caller only trusts a new metadata GET.
        }

        private fun messageUrl(id: String): HttpUrl.Builder {
            require(GmailTrashPolicy.validId(id))
            return HttpUrl.Builder().scheme("https").host("gmail.googleapis.com")
                .addPathSegments("gmail/v1/users/me/messages").addPathSegment(id)
        }
    }

    private class SingleMutationAttempt(val valid: () -> Unit) {
        val attempted = AtomicBoolean(false)
    }

    private suspend fun verifiedToken(email: String, scopes: Set<String>, result: AuthorizationResult): String {
        val token = result.accessToken
        check(!result.hasResolution() && !token.isNullOrBlank() &&
            result.grantedScopes.containsAll(scopes)) {
            "Google did not grant all selected permissions. Review the consent screen."
        }
        val identity = request("https://openidconnect.googleapis.com/v1/userinfo", token)
        check(identity.optString("email").equals(email, ignoreCase = true) && identity.optBoolean("email_verified")) {
            "Google returned a different or unverified email account."
        }
        return token
    }

    companion object {
        const val READ = "https://www.googleapis.com/auth/gmail.readonly"
        const val SEND = "https://www.googleapis.com/auth/gmail.send"
        private const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
        private val supportedPermissions = setOf(READ, SEND) + GmailTrashPolicy.Operation.entries.map { it.grant }
        private val grantLock = Any()
        private const val MUTATION_METADATA_LIMIT = 24_576L
        fun validLocalPermission(permission: String): Boolean = permission in supportedPermissions
        private val addresses = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,63}")
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()

        private val mutationClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                request.tag(SingleMutationAttempt::class.java)?.let { attempt ->
                    if (!attempt.attempted.compareAndSet(false, true)) throw IOException("No Gmail mutation replay.")
                    attempt.valid()
                }
                chain.proceed(request)
            }.build()

        fun validAddress(email: String): Boolean = email.length <= 254 && addresses.matches(email)

        suspend fun request(url: String, token: String, payload: JSONObject? = null): JSONObject =
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                if (payload != null) request.post(payload.toString().toRequestBody("application/json".toMediaType()))
                client.newCall(request.build()).execute().use { response ->
                    check(response.isSuccessful) { "Google API returned HTTP ${response.code}." }
                    JSONObject(response.body?.string().orEmpty())
                }
            }
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        when {
            task.isCanceled -> continuation.cancel()
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
