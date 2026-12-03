package com.omnidev.workspace.data.integration

import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The polling service supplies the recipient and credential for the current owner run. */
internal class TelegramMediaUpload(
    private val token: String,
    private val chatId: Long,
    private val stillAuthorized: suspend () -> Boolean
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TelegramMediaUpload> {
        private val reusableStickerId = Regex("[A-Za-z0-9_-]{1,512}={0,2}")
        private val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()

        internal fun scopedFile(scope: String?, path: String): File? {
            if (scope.isNullOrBlank() || path.isBlank()) return null
            return runCatching {
                val root = File(scope).canonicalFile
                val input = File(path)
                val file = (if (input.isAbsolute) input else File(root, path)).canonicalFile
                file.takeIf { root.parent != null && it != root &&
                    it.path.startsWith(root.path + File.separator) && it.isFile && it.canRead() }
            }.getOrNull()
        }

        private fun failed(message: String, code: String) =
            ToolExecutionResult(message, isError = true, classification = code)
    }

    private val attempted = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var receipt: ToolExecutionResult? = null

    fun confirmedReceipt(): ToolExecutionResult? = receipt

    fun permitsBotAction(action: String?, args: Map<String, String>): Boolean =
        action == "get_bot_info" ||
            (action == "send_sticker" && "chat_id" !in args) ||
            (action in setOf("send_message", "reply_to", "react", "send_photo", "send_document", "get_chat_info") &&
                args["chat_id"]?.trim() == chatId.toString())

    suspend fun isAuthorized(): Boolean = stillAuthorized()

    enum class Kind(val method: String, val field: String, val maxBytes: Long) {
        PHOTO("sendPhoto", "photo", 10_000_000),
        VIDEO("sendVideo", "video", 50_000_000),
        DOCUMENT("sendDocument", "document", 50_000_000),
        STICKER("sendSticker", "sticker", 512_000)
    }

    suspend fun file(scope: String?, args: Map<String, String>): ToolExecutionResult {
        val path = args["file_path"].orEmpty()
        val file = scopedFile(scope, path)
            ?: return failed("Choose a readable file inside the Telegram workspace.", "INVALID_UPLOAD_PATH")
        val kind = when (args["action"]?.trim()?.lowercase()) {
            "upload_photo" -> Kind.PHOTO
            "upload_video" -> Kind.VIDEO
            else -> Kind.DOCUMENT
        }
        return upload(kind, file.name, file.asRequestBody(), args["caption"], file.path)
    }

    suspend fun screenshot(jpeg: ByteArray, caption: String?): ToolExecutionResult =
        upload(Kind.PHOTO, "screenshot.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()), caption, "screenshot")

    suspend fun libraryPhoto(name: String, mimeType: String, bytes: ByteArray): ToolExecutionResult =
        upload(Kind.PHOTO, name, bytes.toRequestBody(mimeType.toMediaType()), null, "library-photo")

    suspend fun sticker(webp: ByteArray): ToolExecutionResult =
        upload(Kind.STICKER, "omni.webp", webp.toRequestBody("image/webp".toMediaType()), null, "sticker")

    suspend fun stickerById(fileId: String?): ToolExecutionResult = withContext(Dispatchers.IO) {
        if (!stillAuthorized()) return@withContext failed("Telegram owner pairing changed.", "USER_ACTION_REQUIRED")
        val id = fileId?.takeIf(reusableStickerId::matches)
            ?: return@withContext failed("Supply a Telegram sticker file_id, not a URL or path.", "INVALID_TOOL_ARGUMENTS")
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart(Kind.STICKER.field, id)
            .build()
        sendForm(Kind.STICKER, form, "sticker-id:$id")
    }

    private suspend fun upload(
        kind: Kind, name: String, body: RequestBody, caption: String?, fileKey: String
    ): ToolExecutionResult =
        withContext(Dispatchers.IO) {
            if (!stillAuthorized()) return@withContext failed("Telegram owner pairing changed.", "USER_ACTION_REQUIRED")
            if (body.contentLength() !in 1..kind.maxBytes)
                return@withContext failed("The file is empty or exceeds Telegram's upload limit.", "INVALID_UPLOAD_SIZE")
            if (caption.orEmpty().length > 1024)
                return@withContext failed("Use a caption of no more than 1024 characters.", "INVALID_TOOL_ARGUMENTS")
            val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("chat_id", chatId.toString())
                .addFormDataPart(kind.field, name, body)
                .apply { if (!caption.isNullOrBlank()) addFormDataPart("caption", caption) }
                .build()
            sendForm(kind, form, fileKey)
        }

    private fun sendForm(kind: Kind, form: MultipartBody, fileKey: String): ToolExecutionResult {
        if (!attempted.add(fileKey))
            return failed("This attachment was already attempted in this run. Check the Telegram chat.",
                "TELEGRAM_UPLOAD_ALREADY_ATTEMPTED")
        val request = Request.Builder().url("https://api.telegram.org/bot$token/${kind.method}").post(form).build()
        return try {
            client.newCall(request).execute().use { response ->
                val json = response.body?.string()?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (json?.has("ok") == true && !json.optBoolean("ok"))
                    return@use failed("Telegram rejected the upload (HTTP ${response.code}).", "TELEGRAM_UPLOAD_REJECTED")
                val result = json?.optJSONObject("result")
                val messageId = result?.optLong("message_id") ?: 0
                if (response.isSuccessful && json?.optBoolean("ok") == true &&
                    messageId > 0 && result?.optJSONObject("chat")?.optLong("id") == chatId) {
                    ToolExecutionResult("Sent to the paired Telegram chat. message_id=$messageId",
                        verification = "Telegram message_id=$messageId").also { receipt = it }
                } else {
                    failed("Telegram did not confirm delivery. Check the chat before retrying.", "TELEGRAM_UPLOAD_UNCERTAIN")
                }
            }
        } catch (_: IOException) {
            failed("The upload connection ended without a delivery receipt. Check the chat before retrying.",
                "TELEGRAM_UPLOAD_UNCERTAIN")
        }
    }
}
