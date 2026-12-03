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
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Separate opt-in per Google editor. Tokens are short-lived, held in this call only, never retained. */
internal class GoogleEditorAccess(context: Context) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)

    private val grants by lazy {
        EncryptedSharedPreferences.create(app, "omnidev_google_editor_reads_v1",
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    private fun key(service: GoogleEditorService, email: String) = "${service.name}:$email"

    fun accounts(service: GoogleEditorService): List<String> {
        val prefix = "${service.name}:"
        return grants.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            .filter(DriveReadPolicy::validEmail).sorted()
    }

    fun disconnect(service: GoogleEditorService, email: String): Boolean =
        grants.edit().remove(key(service, email)).commit()

    suspend fun authorize(service: GoogleEditorService, email: String): AuthorizationResult {
        require(DriveReadPolicy.validEmail(email))
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(setOf(service.scope, GoogleEditorPolicy.EMAIL_SCOPE).map(::Scope))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitEditorResult()
    }

    suspend fun connect(service: GoogleEditorService, email: String, result: AuthorizationResult) =
        withContext(Dispatchers.IO) {
            verifiedToken(service, email, result)
            check(grants.edit().putString(key(service, email), UUID.randomUUID().toString()).commit())
        }

    suspend fun <T> withReadAccess(service: GoogleEditorService, email: String, access: suspend (EditorSession) -> T): T =
        withContext(Dispatchers.IO) {
            val key = key(service, email)
            val version = grants.getString(key, null) ?: throw EditorPermissionRequired()
            val valid: () -> Unit = {
                if (grants.getString(key, null) != version) throw EditorPermissionRequired()
            }
            val result = authorize(service, email)
            valid()
            val token = verifiedToken(service, email, result)
            valid()
            access(EditorSession(service, token, valid)).also { valid() }
        }

    private suspend fun verifiedToken(service: GoogleEditorService, email: String, result: AuthorizationResult): String {
        val token = result.accessToken
        if (result.hasResolution() || token.isNullOrBlank() || !GoogleEditorPolicy.acceptScopes(service, result.grantedScopes)) {
            throw EditorPermissionRequired()
        }
        val identity = fetch(IDENTITY, token, 16_384).objectValue()
        if (!identity.optString("email").equals(email, ignoreCase = true) || !identity.optBoolean("email_verified")) {
            throw EditorPermissionRequired()
        }
        return token
    }

    internal class EditorSession(
        private val service: GoogleEditorService,
        private val token: String,
        private val valid: () -> Unit
    ) {
        suspend fun get(url: HttpUrl): JSONObject {
            check(url.isHttps && url.host == service.host && url.port == 443 &&
                url.pathSegments.take(2) == service.path.split('/'))
            valid()
            return fetch(url, token, MAX_RESPONSE_BYTES).also { valid() }.objectValue()
        }
    }

    internal data class Reply(val text: String, val truncated: Boolean) {
        fun objectValue(): JSONObject {
            if (truncated) throw EditorResponseTooLarge()
            return JSONObject(text)
        }
    }

    internal class EditorResponseTooLarge : IllegalStateException()
    internal class EditorPermissionRequired : IllegalStateException()
    internal class EditorHttpFailure(val status: Int) : IllegalStateException()

    private companion object {
        const val MAX_RESPONSE_BYTES = 256 * 1024
        val IDENTITY: HttpUrl = HttpUrl.Builder().scheme("https").host("openidconnect.googleapis.com")
            .addPathSegments("v1/userinfo").build()
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()

        suspend fun fetch(url: HttpUrl, token: String, limit: Int): Reply = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw EditorHttpFailure(response.code)
                val stream = response.body?.byteStream() ?: error("Missing response body.")
                stream.use { bounded(it, limit) }
            }
        }

        suspend fun bounded(stream: InputStream, limit: Int): Reply {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (out.size() <= limit) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(buffer, 0, minOf(buffer.size, limit + 1 - out.size()))
                if (count < 0) break
                out.write(buffer, 0, count)
            }
            val bytes = out.toByteArray()
            return Reply(String(bytes, 0, minOf(bytes.size, limit), Charsets.UTF_8), bytes.size > limit)
        }
    }
}

private suspend fun <T> Task<T>.awaitEditorResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        when {
            task.isCanceled -> continuation.cancel()
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
