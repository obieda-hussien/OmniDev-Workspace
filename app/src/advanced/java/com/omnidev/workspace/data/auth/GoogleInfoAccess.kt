package com.omnidev.workspace.data.auth

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.omnidev.workspace.data.tools.GoogleInfoPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Separate on-device grants for each read capability; tokens never persist. */
internal class GoogleInfoAccess(context: Context, private val service: GoogleInfoPolicy.Service) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)

    @Suppress("DEPRECATION")
    private val prefs by lazy {
        EncryptedSharedPreferences.create(
            app, "omni_google_info_grants_v1",
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }
    private fun key(email: String) = "${service.tool}:$email"
    fun accounts(): List<String> = prefs.all.keys.filter { it.startsWith("${service.tool}:") }
        .map { it.substringAfter(':') }.filter { GmailAccess.validAddress(it) }.sorted()
    fun disconnect(email: String): Boolean = prefs.edit().remove(key(email)).commit()

    suspend fun authorize(email: String): AuthorizationResult {
        require(GmailAccess.validAddress(email))
        return authorization.authorize(AuthorizationRequest.builder().setAccount(Account(email, "com.google"))
            .setRequestedScopes(listOf(Scope(service.scope), Scope(GoogleInfoPolicy.EMAIL_SCOPE)))
            .setOptOutIncludingGrantedScopes(true).build()).awaitInfo()
    }

    suspend fun connect(email: String, result: AuthorizationResult) = withContext(Dispatchers.IO) {
        require(GmailAccess.validAddress(email))
        verifiedToken(email, result) {}
        check(prefs.edit().putString(key(email), UUID.randomUUID().toString()).commit())
    }

    suspend fun read(email: String, args: Map<String, String>): String = withContext(Dispatchers.IO) {
        require(GmailAccess.validAddress(email))
        val request = GoogleInfoPolicy.request(service.tool, args) ?: error("Invalid Google resource.")
        val initial = prefs.getString(key(email), null) ?: error("Access is off for this account.")
        val gate = { check(prefs.getString(key(email), null) == initial) { "The local permission changed." } }
        gate()
        val token = verifiedToken(email, authorize(email), gate)
        val response = get(request.toString(), token, gate)
        gate()
        GoogleInfoPolicy.render(service.tool, response)
    }

    private suspend fun verifiedToken(email: String, result: AuthorizationResult, gate: () -> Unit): String {
        val token = result.accessToken
        check(!result.hasResolution() && !token.isNullOrBlank() && GoogleInfoPolicy.authorizedScopes(service, result.grantedScopes))
        val identity = get("https://openidconnect.googleapis.com/v1/userinfo", token, gate)
        check(identity.optBoolean("email_verified") && identity.optString("email").equals(email, ignoreCase = true))
        return token
    }

    private suspend fun get(url: String, token: String, gate: () -> Unit): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
        gate()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpFailure(response.code)
            gate()
            val payload = response.peekBody(131_073L)
            check(payload.contentLength() <= 131_072L)
            JSONObject(payload.string())
        }
    }

    class HttpFailure(val status: Int) : IllegalStateException()

    private companion object {
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
    }
}

private suspend fun <T> Task<T>.awaitInfo(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { result ->
        if (result.isCanceled) continuation.cancel()
        else if (result.isSuccessful) continuation.resume(result.result)
        else continuation.resumeWithException(result.exception ?: IllegalStateException("Google authorization did not complete."))
    }
}
