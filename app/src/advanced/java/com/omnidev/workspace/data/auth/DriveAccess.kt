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

/** Separate opt-in from Gmail. Tokens are short-lived, held in this call only, never retained. */
internal class DriveAccess(context: Context) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)

    private val grants by lazy {
        EncryptedSharedPreferences.create(app, "omnidev_drive_read_accounts_v1",
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    fun accounts(): List<String> = grants.all.keys.filter(DriveReadPolicy::validEmail).sorted()
    fun disconnect(email: String): Boolean = grants.edit().remove(email).commit()

    suspend fun authorize(email: String): AuthorizationResult {
        require(DriveReadPolicy.validEmail(email))
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(setOf(DriveReadPolicy.READ_SCOPE, DriveReadPolicy.EMAIL_SCOPE).map(::Scope))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitDriveResult()
    }

    suspend fun connect(email: String, result: AuthorizationResult) = withContext(Dispatchers.IO) {
        verifiedToken(email, result)
        check(grants.edit().putString(email, UUID.randomUUID().toString()).commit())
    }

    suspend fun <T> withReadAccess(email: String, access: suspend (DriveSession) -> T): T =
        withContext(Dispatchers.IO) {
            val version = grants.getString(email, null) ?: throw DrivePermissionRequired()
            val valid: () -> Unit = {
                if (grants.getString(email, null) != version) throw DrivePermissionRequired()
            }
            val result = authorize(email)
            valid()
            val token = verifiedToken(email, result)
            valid()
            access(DriveSession(token, valid)).also { valid() }
        }

    private suspend fun verifiedToken(email: String, result: AuthorizationResult): String {
        val token = result.accessToken
        if (result.hasResolution() || token.isNullOrBlank() || !DriveReadPolicy.acceptScopes(result.grantedScopes)) {
            throw DrivePermissionRequired()
        }
        val identity = fetch(IDENTITY, token, 16_384).objectValue()
        if (!identity.optString("email").equals(email, ignoreCase = true) || !identity.optBoolean("email_verified")) {
            throw DrivePermissionRequired()
        }
        return token
    }

    internal class DriveSession(private val token: String, private val valid: () -> Unit) {
        suspend fun get(url: HttpUrl, limit: Int): Reply {
            check(url.isHttps && url.host == "www.googleapis.com" && url.port == 443 &&
                url.pathSegments.take(3) == listOf("drive", "v3", "files"))
            valid()
            return fetch(url, token, limit).also { valid() }
        }
    }

    internal data class Reply(val text: String, val truncated: Boolean) {
        fun objectValue(): JSONObject {
            check(!truncated) { "Google returned more metadata than allowed." }
            return JSONObject(text)
        }
    }

    internal class DrivePermissionRequired : IllegalStateException()
    internal class DriveHttpFailure(val status: Int) : IllegalStateException()

    private companion object {
        val IDENTITY: HttpUrl = HttpUrl.Builder().scheme("https").host("openidconnect.googleapis.com")
            .addPathSegments("v1/userinfo").build()
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()

        suspend fun fetch(url: HttpUrl, token: String, limit: Int): Reply = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw DriveHttpFailure(response.code)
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

private suspend fun <T> Task<T>.awaitDriveResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        when {
            task.isCanceled -> continuation.cancel()
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
