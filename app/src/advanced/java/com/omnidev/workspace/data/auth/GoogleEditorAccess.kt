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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

    private fun prefix(service: GoogleEditorService, write: Boolean): String {
        if (!write) return "${service.name}:"
        return when (service) {
            GoogleEditorService.DOCS -> "DOCS_APPEND:"
            GoogleEditorService.SHEETS -> "SHEETS_WRITE:"
            GoogleEditorService.SLIDES -> error("Slides writes are not supported.")
        }
    }

    private fun key(service: GoogleEditorService, email: String, write: Boolean) =
        prefix(service, write) + email

    fun accounts(service: GoogleEditorService, write: Boolean = false): List<String> {
        val prefix = prefix(service, write)
        return grants.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            .filter(DriveReadPolicy::validEmail).sorted()
    }

    fun disconnect(service: GoogleEditorService, email: String, write: Boolean = false): Boolean =
        grants.edit().remove(key(service, email, write)).commit()

    suspend fun authorize(
        service: GoogleEditorService, email: String, write: Boolean = false
    ): AuthorizationResult {
        require(DriveReadPolicy.validEmail(email) && (!write || service != GoogleEditorService.SLIDES))
        val serviceScope = if (write) DocsAppendPolicy.WRITE_SCOPE else service.scope
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(setOf(serviceScope, GoogleEditorPolicy.EMAIL_SCOPE).map(::Scope))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitEditorResult()
    }

    suspend fun connect(
        service: GoogleEditorService, email: String, result: AuthorizationResult, write: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val grantKey = key(service, email, write)
        verifiedToken(service, email, result, write)
        check(grants.edit().putString(grantKey, UUID.randomUUID().toString()).commit())
    }

    suspend fun <T> withReadAccess(service: GoogleEditorService, email: String, access: suspend (EditorSession) -> T): T =
        withGrant(service, email, write = false, access)

    suspend fun <T> withDocsAppendAccess(email: String, access: suspend (EditorSession) -> T): T =
        withGrant(GoogleEditorService.DOCS, email, write = true, access)

    suspend fun <T> withSheetsWriteAccess(email: String, access: suspend (EditorSession) -> T): T =
        withGrant(GoogleEditorService.SHEETS, email, write = true, access)

    private suspend fun <T> withGrant(
        service: GoogleEditorService, email: String, write: Boolean, access: suspend (EditorSession) -> T
    ): T = withContext(Dispatchers.IO) {
        val key = key(service, email, write)
        val version = grants.getString(key, null) ?: throw EditorPermissionRequired()
        val valid: () -> Unit = {
            if (grants.getString(key, null) != version) throw EditorPermissionRequired()
        }
        val result = authorize(service, email, write)
        valid()
        val token = verifiedToken(service, email, result, write)
        valid()
        access(EditorSession(service, token, valid, write)).also { if (!write) valid() }
    }

    private suspend fun verifiedToken(
        service: GoogleEditorService, email: String, result: AuthorizationResult, write: Boolean
    ): String {
        val token = result.accessToken
        val accepted = if (write) DocsAppendPolicy.acceptScopes(result.grantedScopes)
            else GoogleEditorPolicy.acceptScopes(service, result.grantedScopes)
        if (result.hasResolution() || token.isNullOrBlank() || !accepted) {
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
        private val valid: () -> Unit,
        private val write: Boolean
    ) {
        suspend fun appendDocs(document: DocsAppendPolicy.Target, request: JSONObject): JSONObject {
            check(write && service == GoogleEditorService.DOCS && GoogleEditorPolicy.resourceId(document.id))
            val url = HttpUrl.Builder().scheme("https").host(service.host)
                .addPathSegments(service.path).addPathSegment("${document.id}:batchUpdate").build()
            return fetch(url, token, 16_384, request, valid).objectValue()
        }

        suspend fun createDocs(request: JSONObject): JSONObject {
            check(write && service == GoogleEditorService.DOCS)
            val url = HttpUrl.Builder().scheme("https").host(service.host).addPathSegments(service.path)
                .addQueryParameter("fields", "documentId,title").build()
            return fetch(url, token, 16_384, request, valid).objectValue()
        }

        suspend fun createSheets(request: JSONObject): JSONObject {
            check(write && service == GoogleEditorService.SHEETS)
            val url = HttpUrl.Builder().scheme("https").host(service.host).addPathSegments(service.path)
                .addQueryParameter("fields", "spreadsheetId,properties(title),sheets(properties(title))").build()
            return fetch(url, token, 16_384, request, valid).objectValue()
        }

        suspend fun updateSheets(target: SheetsWritePolicy.Target, request: JSONObject): JSONObject {
            check(write && service == GoogleEditorService.SHEETS && GoogleEditorPolicy.resourceId(target.bookId))
            val url = HttpUrl.Builder().scheme("https").host(service.host).addPathSegments(service.path)
                .addPathSegment(target.bookId).addPathSegment("values:batchUpdateByDataFilter").build()
            return fetch(url, token, 24_576, request, valid).objectValue()
        }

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

    private class SingleMutationAttempt(val validate: () -> Unit) {
        val sent = AtomicBoolean(false)
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 256 * 1024
        val IDENTITY: HttpUrl = HttpUrl.Builder().scheme("https").host("openidconnect.googleapis.com")
            .addPathSegments("v1/userinfo").build()
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                request.tag(SingleMutationAttempt::class.java)?.let { attempt ->
                    if (!attempt.sent.compareAndSet(false, true)) throw IOException("No automatic Google editor write retry.")
                    attempt.validate()
                }
                chain.proceed(request)
            }.build()

        suspend fun fetch(
            url: HttpUrl, token: String, limit: Int, body: JSONObject? = null, valid: () -> Unit = {}
        ): Reply = withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url).header("Authorization", "Bearer $token")
            if (body == null) builder.get() else {
                builder.tag(SingleMutationAttempt::class.java, SingleMutationAttempt(valid))
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
            }
            currentCoroutineContext().ensureActive()
            valid()
            client.newCall(builder.build()).execute().use { response ->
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
