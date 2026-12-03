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
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class DriveGrant(val key: String, val label: String) {
    READ("read", "Search and read"), WRITE("write", "Create and rename"),
    TRASH("trash", "Move to trash"), RESTORE("restore", "Restore from trash"), SHARE("share", "Share with named people");

    val oauthScope: String get() = if (this == READ) DriveReadPolicy.READ_SCOPE
        else "https://www.googleapis.com/auth/drive.file"
}

/** Local grants are distinct even where Google's scopes are the same; tokens never persist. */
internal class DriveAccess(context: Context, private val grant: DriveGrant = DriveGrant.READ) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)

    private val grants by lazy {
        EncryptedSharedPreferences.create(app, "omnidev_drive_${grant.key}_accounts_v1",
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
            .setRequestedScopes(setOf(grant.oauthScope, DriveReadPolicy.EMAIL_SCOPE).map(::Scope))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitDriveResult()
    }

    suspend fun connect(email: String, result: AuthorizationResult) = withContext(Dispatchers.IO) {
        verifiedToken(email, result)
        check(grants.edit().putString(email, UUID.randomUUID().toString()).commit())
    }

    suspend fun <T> withReadAccess(email: String, access: suspend (DriveSession) -> T): T {
        check(grant == DriveGrant.READ)
        return withGrant(email, access)
    }

    suspend fun mutationGrantVersion(email: String): String = withContext(Dispatchers.IO) {
        check(grant != DriveGrant.READ)
        grants.getString(email, null) ?: throw DrivePermissionRequired()
    }

    suspend fun <T> withMutationAccess(
        email: String, expectedVersion: String, access: suspend (DriveSession) -> T
    ): T {
        check(grant != DriveGrant.READ && expectedVersion.isNotBlank())
        return withGrant(email, access, expectedVersion)
    }

    private suspend fun <T> withGrant(
        email: String, access: suspend (DriveSession) -> T, expectedVersion: String? = null
    ): T =
        withContext(Dispatchers.IO) {
            val version = grants.getString(email, null) ?: throw DrivePermissionRequired()
            if (expectedVersion != null && version != expectedVersion) throw DrivePermissionRequired()
            val valid: () -> Unit = {
                if (grants.getString(email, null) != version) throw DrivePermissionRequired()
            }
            val result = authorize(email)
            valid()
            val token = verifiedToken(email, result)
            valid()
            access(DriveSession(token, valid, grant)).also { valid() }
        }

    private suspend fun verifiedToken(email: String, result: AuthorizationResult): String {
        val token = result.accessToken
        val granted = result.grantedScopes
        val scopesOk = if (grant == DriveGrant.READ) DriveReadPolicy.acceptScopes(granted) else {
            grant.oauthScope in granted && (DriveReadPolicy.EMAIL_SCOPE in granted || "email" in granted) &&
                granted.all { it in setOf(grant.oauthScope, DriveReadPolicy.EMAIL_SCOPE, "email", "openid") }
        }
        if (result.hasResolution() || token.isNullOrBlank() || !scopesOk) {
            throw DrivePermissionRequired()
        }
        val identity = fetch(IDENTITY, token, 16_384).objectValue()
        if (!identity.optString("email").equals(email, ignoreCase = true) || !identity.optBoolean("email_verified")) {
            throw DrivePermissionRequired()
        }
        return token
    }

    internal class DriveSession(
        private val token: String, private val valid: () -> Unit, private val grant: DriveGrant
    ) {
        suspend fun mutate(url: HttpUrl, action: String, body: JSONObject): Reply {
            val segments = url.pathSegments
            check(url.isHttps && url.host == "www.googleapis.com" && url.port == 443 &&
                segments.take(3) == listOf("drive", "v3", "files"))
            val method = when (action) {
                "create_folder" -> "POST".also { check(grant == DriveGrant.WRITE && segments.size == 3) }
                "rename" -> "PATCH".also { check(grant == DriveGrant.WRITE && segments.size == 4) }
                "trash" -> "PATCH".also { check(grant == DriveGrant.TRASH && segments.size == 4) }
                "restore" -> "PATCH".also { check(grant == DriveGrant.RESTORE && segments.size == 4) }
                "share" -> "POST".also {
                    check(grant == DriveGrant.SHARE && segments.size == 5 && segments.last() == "permissions")
                }
                else -> error("Unsupported Drive mutation.")
            }
            valid()
            return fetch(url, token, 16_384, method, body, valid).also { valid() }
        }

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

        suspend fun fetch(
            url: HttpUrl, token: String, limit: Int, method: String = "GET",
            payload: JSONObject? = null, beforeRequest: () -> Unit = {}
        ): Reply = withContext(Dispatchers.IO) {
            val once = payload?.toString()?.toRequestBody("application/json".toMediaType())?.let { body ->
                object : RequestBody() {
                    override fun contentType() = body.contentType()
                    override fun contentLength() = body.contentLength()
                    override fun isOneShot() = true
                    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
                }
            }
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .method(method, once).build()
            currentCoroutineContext().ensureActive()
            beforeRequest()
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
