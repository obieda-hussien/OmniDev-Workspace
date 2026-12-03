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
import com.omnidev.workspace.data.tools.FormsDraftPolicy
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

/** Separate local Forms draft grants; no bearer tokens or titles are persisted. */
internal class FormsDraftAccess(context: Context) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)

    @Suppress("DEPRECATION")
    private val prefs by lazy {
        EncryptedSharedPreferences.create(
            app, "omni_google_forms_draft_grants_v1",
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun accounts(): List<String> = prefs.all.keys.filter(DriveReadPolicy::validEmail).sorted()
    fun disconnect(account: String): Boolean = prefs.edit().remove(account).commit()
    suspend fun generation(account: String): String? = withContext(Dispatchers.IO) { prefs.getString(account, null) }

    suspend fun authorize(account: String): AuthorizationResult {
        require(DriveReadPolicy.validEmail(account))
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(account, "com.google"))
            .setRequestedScopes(listOf(Scope(FormsDraftPolicy.SCOPE), Scope(FormsDraftPolicy.EMAIL_SCOPE)))
            .setOptOutIncludingGrantedScopes(true).build()).awaitFormsGrant()
    }

    suspend fun connect(account: String, result: AuthorizationResult) = withContext(Dispatchers.IO) {
        require(DriveReadPolicy.validEmail(account))
        verifiedToken(account, result) {}
        check(prefs.edit().putString(account, UUID.randomUUID().toString()).commit())
    }

    suspend fun create(account: String, generation: String, title: String): String = withContext(Dispatchers.IO) {
        require(DriveReadPolicy.validEmail(account))
        val gate = { check(prefs.getString(account, null) == generation) }
        gate()
        val token = verifiedToken(account, authorize(account), gate)
        val initial = request(FormsDraftPolicy.createUrl, token, gate, FormsDraftPolicy.body(title))
        val id = requireNotNull(FormsDraftPolicy.createdId(initial, title))
        val final = if (FormsDraftPolicy.needsReadback(initial))
            request(FormsDraftPolicy.readbackUrl(id), token, gate) else initial
        check(FormsDraftPolicy.verified(final, id, title))
        id
    }

    private suspend fun verifiedToken(account: String, result: AuthorizationResult, gate: () -> Unit): String {
        val token = result.accessToken
        val scopes = result.grantedScopes
        val allowed = setOf(FormsDraftPolicy.SCOPE, FormsDraftPolicy.EMAIL_SCOPE, "email", "openid")
        check(!result.hasResolution() && !token.isNullOrBlank() && FormsDraftPolicy.SCOPE in scopes &&
            (FormsDraftPolicy.EMAIL_SCOPE in scopes || "email" in scopes) && scopes.all { it in allowed })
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

private suspend fun <T> Task<T>.awaitFormsGrant(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (task.isCanceled) continuation.cancel()
        else if (task.isSuccessful) continuation.resume(task.result)
        else continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization did not complete."))
    }
}
