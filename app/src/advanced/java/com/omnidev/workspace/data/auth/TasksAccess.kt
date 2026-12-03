package com.omnidev.workspace.data.auth

import android.accounts.Account
import android.content.Context
import android.util.AtomicFile
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.omnidev.workspace.data.tools.TasksReadPolicy
import com.omnidev.workspace.data.tools.TasksWritePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class TasksPermission(val scope: String, val filename: String, val label: String) {
    READ("https://www.googleapis.com/auth/tasks.readonly", "omni-tasks-grant-v1", "Read tasks"),
    WRITE("https://www.googleapis.com/auth/tasks", "omni-tasks-write-grant-v1", "Create and complete tasks")
}

/** Each permission stores an account digest and a random generation, never OAuth tokens or task data. */
internal class TasksAccess(context: Context, private val permission: TasksPermission = TasksPermission.READ) {
    private val app = context.applicationContext
    val authorization = Identity.getAuthorizationClient(app)
    private val localGrant = AtomicFile(File(app.noBackupFilesDir, permission.filename))

    fun enabled(): Boolean = readGrant() != null

    fun disconnect(): Boolean = synchronized(grantLock) {
        localGrant.delete()
        !localGrant.baseFile.exists() && readGrant() == null
    }

    suspend fun authorize(email: String): AuthorizationResult {
        require(TasksReadPolicy.address(email) == email)
        return authorization.authorize(AuthorizationRequest.builder()
            .setAccount(Account(email, "com.google"))
            .setRequestedScopes(listOf(Scope(permission.scope), Scope(EMAIL_SCOPE)))
            .setOptOutIncludingGrantedScopes(true)
            .build()).awaitTasksResult()
    }

    suspend fun connect(email: String, result: AuthorizationResult) {
        require(TasksReadPolicy.address(email) == email)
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

    suspend fun read(email: String, listTitle: String?): String {
        check(permission == TasksPermission.READ)
        return authorized(email) { token, valid, _ ->
            val lists = get(TasksReadPolicy.listsUrl(), token, valid)
            if (listTitle == null) return@authorized TasksReadPolicy.renderLists(lists)
            val id = TasksReadPolicy.listId(lists, listTitle)
                ?: return@authorized TasksReadPolicy.unavailableList(lists)
            TasksReadPolicy.renderTasks(get(TasksReadPolicy.tasksUrl(id), token, valid))
        }
    }

    suspend fun writeTargets(email: String, listTitle: String): String {
        check(permission == TasksPermission.WRITE)
        return authorized(email) { token, valid, _ ->
            val lists = get(TasksReadPolicy.listsUrl(), token, valid)
            val id = TasksReadPolicy.listId(lists, listTitle)
                ?: return@authorized TasksReadPolicy.unavailableList(lists)
            val response = get(TasksWritePolicy.writeTargetsUrl(id).toString(), token, valid)
            TasksWritePolicy.writeTargets(response, id)
        }
    }

    data class Preview(val listTitle: String, val task: TasksWritePolicy.Task?, val generation: String)

    suspend fun preview(mutation: TasksWritePolicy.Mutation): Preview {
        check(permission == TasksPermission.WRITE)
        return authorized(mutation.email) { token, valid, generation -> describe(mutation, token, valid, generation) }
    }

    suspend fun change(mutation: TasksWritePolicy.Mutation, approved: Preview): String {
        check(permission == TasksPermission.WRITE)
        return authorized(mutation.email, approved.generation) { token, valid, generation ->
            val current = describe(mutation, token, valid, generation)
            check(current == approved) { "Tasks target changed after preview." }
            val creating = mutation.taskId == null
            val body = if (creating) JSONObject().put("title", requireNotNull(mutation.title))
                else JSONObject().put("status", "completed")
            val url = TasksWritePolicy.writeUrl(mutation)
            val bytes = body.toString().toRequestBody("application/json".toMediaType())
            val oneShot = object : RequestBody() {
                override fun contentType() = bytes.contentType()
                override fun contentLength() = bytes.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = bytes.writeTo(sink)
            }
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .method(if (creating) "POST" else "PATCH", oneShot)
                .apply { current.task?.let { header("If-Match", it.etag) } }.build()
            val reply = fetch(request, valid)
            TasksWritePolicy.receipt(mutation, reply) ?: error("Tasks outcome was not verified.")
        }
    }

    private suspend fun describe(
        mutation: TasksWritePolicy.Mutation, token: String, valid: () -> Unit, generation: String
    ): Preview {
        val list = get(TasksWritePolicy.listUrl(mutation.listId).toString(), token, valid)
        check(list.optString("id") == mutation.listId)
        val name = list.optString("title").takeIf { TasksWritePolicy.visible(it) }
            ?: error("Unsafe or missing task list title.")
        val task = mutation.taskId?.let {
            val metadata = get(TasksWritePolicy.taskMetadataUrl(mutation.listId, it).toString(), token, valid)
            TasksWritePolicy.pendingTask(metadata, it) ?: error("Task is not eligible for completion.")
        }
        return Preview(name, task, generation)
    }

    private suspend fun <T> authorized(
        email: String, expected: String? = null, block: suspend (String, () -> Unit, String) -> T
    ): T = withContext(Dispatchers.IO) {
        require(TasksReadPolicy.address(email) == email)
        val initial = readGrant()?.takeIf { it.startsWith(digest(email) + ":") && (expected == null || expected == it) }
            ?: error("Tasks permission is off or changed for the selected account.")
        fun valid() { check(readGrant() == initial) { "Tasks permission changed." } }
        val result = authorize(email)
        valid()
        val token = verifiedToken(email, result, ::valid)
        valid()
        block(token, ::valid, initial).also { valid() }
    }

    private suspend fun verifiedToken(
        email: String, result: AuthorizationResult, checkLocalGrant: () -> Unit
    ): String {
        val token = result.accessToken
        val granted = result.grantedScopes
        val scopeOk = if (permission == TasksPermission.READ) permission.scope in granted else
            permission.scope in granted && (EMAIL_SCOPE in granted || "email" in granted) &&
                granted.all { it in setOf(permission.scope, EMAIL_SCOPE, "email", "openid") }
        check(!result.hasResolution() && !token.isNullOrBlank() && scopeOk) {
            "Google did not grant the selected Tasks permission."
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
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        private suspend fun get(url: String, token: String, beforeRequest: () -> Unit): JSONObject =
            fetch(Request.Builder().url(url).header("Authorization", "Bearer $token").get().build(), beforeRequest)

        private suspend fun fetch(request: Request, beforeRequest: () -> Unit): JSONObject =
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                beforeRequest()
                http.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Google API rejected the Tasks request." }
                    beforeRequest()
                    val body = response.peekBody(RESPONSE_LIMIT + 1)
                    check(body.contentLength() <= RESPONSE_LIMIT) { "Tasks response is too large." }
                    JSONObject(body.string())
                }
            }
    }
}

private suspend fun <T> Task<T>.awaitTasksResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        when {
            task.isCanceled -> continuation.cancel()
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
