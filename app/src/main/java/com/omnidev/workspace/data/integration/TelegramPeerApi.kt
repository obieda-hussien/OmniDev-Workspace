package com.omnidev.workspace.data.integration

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Uses the listener's token and never retries an uncertain write. */
internal object TelegramPeerApi {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(12, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    sealed interface Result {
        data class Accepted(val value: Any?) : Result
        data class Rejected(val code: Int, val description: String = "") : Result
        data object Uncertain : Result
    }

    fun send(token: String, target: String, text: String, replyTo: Long? = null): Result =
        post(token, "sendMessage", JSONObject().put("chat_id", target.toLongOrNull() ?: target)
            .put("text", text).apply {
                if (replyTo != null) put("reply_parameters", JSONObject().put("message_id", replyTo))
            })

    fun reaction(token: String, peerId: Long, messageId: Long): Boolean =
        (post(token, "setMessageReaction", JSONObject().put("chat_id", peerId).put("message_id", messageId)
            .put("reaction", JSONArray().put(JSONObject().put("type", "emoji").put("emoji", "👍"))))
            as? Result.Accepted)?.value == true

    fun approvalPrompt(token: String, chatId: Long, messageId: Long, id: String, text: String): Boolean {
        val buttons = JSONArray()
            .put(JSONObject().put("text", "Approve").put("callback_data", "omni_approval:$id:yes"))
            .put(JSONObject().put("text", "Deny").put("callback_data", "omni_approval:$id:no"))
        val result = post(token, "sendMessage", JSONObject().put("chat_id", chatId).put("text", text)
            .put("reply_parameters", JSONObject().put("message_id", messageId))
            .put("reply_markup", JSONObject().put("inline_keyboard", JSONArray().put(buttons))))
        val message = (result as? Result.Accepted)?.value as? JSONObject
        return (message?.optLong("message_id") ?: 0) > 0 && message?.optJSONObject("chat")?.optLong("id") == chatId
    }

    fun answerCallback(token: String, id: String, text: String) {
        post(token, "answerCallbackQuery", JSONObject().put("callback_query_id", id).put("text", text))
    }

    private fun post(token: String, method: String, body: JSONObject): Result = try {
        val request = Request.Builder().url("https://api.telegram.org/bot$token/$method")
            .post(body.toString().toRequestBody(jsonType)).build()
        client.newCall(request).execute().use { response ->
            val payload = response.body?.string()?.let { runCatching { JSONObject(it) }.getOrNull() }
            when {
                payload?.optBoolean("ok") == true && response.isSuccessful -> Result.Accepted(payload.opt("result"))
                payload?.has("ok") == true && !payload.optBoolean("ok") -> Result.Rejected(
                    payload.optInt("error_code"), payload.optString("description").take(400))
                else -> Result.Uncertain
            }
        }
    } catch (_: IOException) {
        Result.Uncertain
    }
}
