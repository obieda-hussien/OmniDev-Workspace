package com.omnidev.workspace.data.integration

import android.util.AtomicFile
import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Durable boundary of paired Telegram Agent/Swarm text and reply sends. */
internal class TelegramTextDelivery(
    private val run: TelegramConfirmation.Run,
    private val checkpoint: TelegramTextCheckpoint
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TelegramTextDelivery> {
        private val mediaType = "application/json; charset=utf-8".toMediaType()
        private val client = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .authenticator(okhttp3.Authenticator.NONE)
            .proxyAuthenticator(okhttp3.Authenticator.NONE)
            .callTimeout(30, TimeUnit.SECONDS).build()

        internal fun checkpoint(directory: File, botFingerprint: String, chatId: Long): TelegramTextCheckpoint {
            require(botFingerprint.matches(Regex("[a-f0-9]{64}")) && chatId > 0)
            val scope = MessageDigest.getInstance("SHA-256")
                .digest("$botFingerprint:$chatId".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val file = AtomicFile(File(directory, "telegram-text-v1-$scope"))
            val backup = File(file.baseFile.path + ".bak")
            val incomplete = File(file.baseFile.path + ".new")
            return TelegramTextCheckpoint(object : TelegramTextCheckpoint.Store {
                override fun read(): String? = try {
                    file.openRead().use { input ->
                        val bounded = ByteArray(48)
                        val content = java.io.ByteArrayOutputStream(48)
                        while (content.size() < bounded.size) {
                            val size = input.read(bounded, 0, bounded.size - content.size())
                            if (size < 0) break
                            if (size == 0) throw java.io.IOException("Invalid Telegram checkpoint read")
                            content.write(bounded, 0, size)
                        }
                        check(content.size() < bounded.size)
                        content.toString("UTF-8")
                    }
                } catch (failure: FileNotFoundException) {
                    if (!file.baseFile.exists() && !backup.exists() && !incomplete.exists()) null else throw failure
                }

                override fun write(value: String) {
                    val output = file.startWrite()
                    try {
                        output.write(value.toByteArray(Charsets.UTF_8))
                        output.fd.sync()
                        file.finishWrite(output)
                    } catch (failure: Exception) {
                        file.failWrite(output)
                        throw failure
                    }
                }
            })
        }

        internal fun unknown(ownerMessageId: Long) = "Telegram delivery is unverified for owner request $ownerMessageId. " +
            "Check the paired chat. Omni will not retry. After checking, use /delivery_checked $ownerMessageId " +
            "to allow a new, explicitly requested text send."

        internal fun unavailable() =
            "Omni could not verify its Telegram delivery checkpoint. No automatic text send or retry is allowed."
    }

    /** Does not hand raw Telegram response content, credentials or message bodies to the agent. */
    suspend fun send(action: String, args: Map<String, String>): ToolExecutionResult {
        if (!run.authorized() || args["chat_id"]?.trim() != run.owner.chatId.toString()) {
            return fail("Telegram owner pairing changed or the destination is not the paired chat.", "USER_ACTION_REQUIRED")
        }
        val text = args["message"]?.takeIf { it.length in 1..4_096 && it.isNotBlank() }
            ?: return fail("Provide one Telegram text message, at most 4096 characters.", "INVALID_TOOL_ARGUMENTS")
        val requestedReply = args["message_id"]
        val replyTo = requestedReply?.toLongOrNull()?.takeIf { it > 0 }
        if ((requestedReply != null || action == "reply_to") && replyTo == null) {
            return fail("Provide the exact positive Telegram message_id to reply to.", "INVALID_TOOL_ARGUMENTS")
        }
        val payload = JSONObject().put("chat_id", run.owner.chatId).put("text", text)
            .put("parse_mode", args["parse_mode"] ?: "Markdown")
        if (replyTo != null) payload.put("reply_parameters", JSONObject().put("message_id", replyTo))
        val bytes = payload.toString().toRequestBody(mediaType)
        val oneShot = object : RequestBody() {
            override fun contentType() = bytes.contentType()
            override fun contentLength() = bytes.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = bytes.writeTo(sink)
        }
        val request = Request.Builder().url("https://api.telegram.org/bot${run.token}/sendMessage")
            .post(oneShot).build()

        currentCoroutineContext().ensureActive()
        when (val decision = checkpoint.begin(run.messageId)) {
            TelegramTextCheckpoint.Decision.Start -> Unit
            is TelegramTextCheckpoint.Decision.PriorReceipt ->
                return fail("This run has a confirmed prior text send (message_id=${decision.telegramMessageId}). " +
                    "This additional send was not attempted.", "TELEGRAM_TEXT_ALREADY_ATTEMPTED")
            is TelegramTextCheckpoint.Decision.Uncertain -> return fail(unknown(decision.ownerMessageId))
            TelegramTextCheckpoint.Decision.Unavailable -> return fail(unavailable())
            TelegramTextCheckpoint.Decision.AlreadyChecked ->
                return fail("The existing Telegram text attempt cannot be repeated in this run.", "TELEGRAM_TEXT_ALREADY_ATTEMPTED")
        }

        return try {
            currentCoroutineContext().ensureActive()
            if (!run.authorized()) {
                return if (checkpoint.reject(run.messageId)) {
                    fail("Telegram owner pairing changed. No message was sent.", "USER_ACTION_REQUIRED")
                } else fail(unknown(run.messageId))
            }
            client.newCall(request).execute().use { response ->
                val json = JSONObject(response.peekBody(128 * 1024L).string())
                val result = json.optJSONObject("result")
                val messageId = result?.optLong("message_id") ?: 0
                if (response.isSuccessful && json.opt("ok") == true && messageId > 0 &&
                    result?.optJSONObject("chat")?.optLong("id") == run.owner.chatId &&
                    checkpoint.complete(run.messageId, messageId)) {
                    ToolExecutionResult("Telegram confirmed the paired text send. message_id=$messageId",
                        verification = "Telegram message_id=$messageId")
                } else if (response.code in 400..499 && json.opt("ok") == false &&
                    json.optInt("error_code") == response.code && checkpoint.reject(run.messageId)) {
                    fail("Telegram rejected this text send (HTTP ${response.code}). No automatic retry.",
                        "TELEGRAM_TEXT_REJECTED")
                } else {
                    fail(unknown(run.messageId))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled // pending remains: the action may already have reached Telegram
        } catch (_: Exception) {
            fail(unknown(run.messageId))
        }
    }

    private fun fail(message: String, classification: String = "TELEGRAM_TEXT_UNCERTAIN") =
        ToolExecutionResult(message, isError = true, classification = classification, retryable = false)
}
