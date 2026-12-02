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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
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

    fun accounts(): Map<String, Set<String>> = grants.all.keys.sorted().associateWith(::permissions)
    fun permissions(email: String): Set<String> = grants.getStringSet(email, emptySet()).orEmpty().toSet()
    fun disconnect(email: String): Boolean = grants.edit().remove(email).commit()

    suspend fun authorize(email: String, scopes: Set<String>): AuthorizationResult {
        require(validAddress(email) && scopes.isNotEmpty() && scopes.all { it in supportedScopes })
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes((scopes + EMAIL_SCOPE).map(::Scope))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitResult()
    }

    suspend fun connect(email: String, scopes: Set<String>, result: AuthorizationResult) {
        verifiedToken(email, scopes, result)
        check(grants.edit().putStringSet(email, scopes).commit())
    }

    suspend fun token(email: String, scope: String): String {
        check(scope in permissions(email)) { "Grant this permission under Linked accounts first." }
        val token = verifiedToken(email, setOf(scope), authorize(email, setOf(scope)))
        check(scope in permissions(email)) { "Account access changed. Connect it again in Settings." }
        return token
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
        private val supportedScopes = setOf(READ, SEND)
        private val addresses = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,63}")
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()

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
