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
import com.omnidev.workspace.data.tools.GoogleChatSendPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Separate Google Chat write grants for exact account/space pairs; no tokens or message bodies persist. */
internal class GoogleChatSendAccess(context: Context) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)

    @Suppress("DEPRECATION")
    private val prefs by lazy {
        EncryptedSharedPreferences.create(
            app, "omni_google_chat_send_grants_v1",
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    data class Target(val account: String, val space: String)

    private fun key(account: String, space: String): String {
        require(DriveReadPolicy.validEmail(account) && GoogleChatSendPolicy.spaceId(space) != null)
        return "$account\n$space"
    }

    fun targets(): List<Target> = prefs.all.keys.sorted().mapNotNull { item ->
        val fields = item.split('\n')
        if (fields.size == 2 && DriveReadPolicy.validEmail(fields[0]) &&
            GoogleChatSendPolicy.spaceId(fields[1]) != null) Target(fields[0], fields[1]) else null
    }

    fun disconnect(target: Target): Boolean = prefs.edit().remove(key(target.account, target.space)).commit()
    suspend fun generation(account: String, space: String): String? =
        withContext(Dispatchers.IO) { prefs.getString(key(account, space), null) }

    private fun assertGrant(account: String, space: String, generation: String) {
        check(prefs.getString(key(account, space), null) == generation)
    }

    suspend fun authorize(account: String): AuthorizationResult {
        require(DriveReadPolicy.validEmail(account))
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(account, "com.google"))
            .setRequestedScopes(GoogleChatSendPolicy.scopes.map(::Scope))
            .setOptOutIncludingGrantedScopes(true).build()).awaitChatSendGrant()
    }

    suspend fun connect(account: String, space: String, result: AuthorizationResult) = withContext(Dispatchers.IO) {
        val binding = key(account, space)
        val token = verifiedToken(account, result) {}
        namedSpace(space, token) {}
        check(prefs.edit().putString(binding, UUID.randomUUID().toString()).commit())
    }

    suspend fun preview(account: String, space: String, generation: String): String = withContext(Dispatchers.IO) {
        val gate = { assertGrant(account, space, generation) }
        gate()
        val token = verifiedToken(account, authorize(account), gate)
        namedSpace(space, token, gate)
    }

    suspend fun send(account: String, space: String, generation: String, label: String, text: String): String =
        withContext(Dispatchers.IO) {
            val gate = { assertGrant(account, space, generation) }
            gate()
            val token = verifiedToken(account, authorize(account), gate)
            check(namedSpace(space, token, gate) == label)
            val response = request(GoogleChatSendPolicy.messageUrl(space, UUID.randomUUID()), token, gate,
                GoogleChatSendPolicy.body(text))
            requireNotNull(GoogleChatSendPolicy.receipt(response, space, text))
        }

    private suspend fun namedSpace(space: String, token: String, gate: () -> Unit): String =
        requireNotNull(GoogleChatSendPolicy.namedSpace(request(GoogleChatSendPolicy.spaceUrl(space), token, gate), space))

    private suspend fun verifiedToken(account: String, result: AuthorizationResult, gate: () -> Unit): String {
        val token = result.accessToken
        val scopes = result.grantedScopes
        val allowed = GoogleChatSendPolicy.scopes + setOf("email", "openid")
        check(!result.hasResolution() && !token.isNullOrBlank() && GoogleChatSendPolicy.SEND in scopes && GoogleChatSendPolicy.READ_TARGET in scopes &&
            (GoogleChatSendPolicy.EMAIL in scopes || "email" in scopes) && scopes.all { it in allowed })
        val identity = request(identityUrl, token, gate)
        check(identity.opt("email_verified") == true && identity.optString("email").equals(account, true))
        return token
    }

    private suspend fun request(url: HttpUrl, token: String, gate: () -> Unit, body: JSONObject? = null): JSONObject {
        val builder = Request.Builder().url(url).header("Authorization", "Bearer $token")
        if (body != null) {
            val payload = body.toString().toRequestBody("application/json".toMediaType())
            builder.post(object : RequestBody() {
                override fun contentType() = payload.contentType()
                override fun contentLength() = payload.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
            })
        }
        currentCoroutineContext().ensureActive()
        gate()
        return client.newCall(builder.build()).execute().use { answer ->
            check(answer.isSuccessful)
            gate()
            val response = answer.peekBody(16_385L)
            check(response.contentLength() <= 16_384L)
            JSONObject(response.string())
        }
    }

    private companion object {
        val identityUrl = HttpUrl.Builder().scheme("https").host("openidconnect.googleapis.com")
            .addPathSegments("v1/userinfo").build()
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
    }
}

private suspend fun <T> Task<T>.awaitChatSendGrant(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (task.isCanceled) continuation.cancel()
        else if (task.isSuccessful) continuation.resume(task.result)
        else continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization did not complete."))
    }
}
