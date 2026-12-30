package com.omnidev.workspace.data.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import com.omnidev.workspace.data.integration.WhatsAppBridgeClient
import com.omnidev.workspace.data.accessibility.SemanticUITool

/**
 * AI-callable WhatsApp Business Cloud API tool.
 *
 * Uses Meta's official WhatsApp Business Cloud API (v26.0) to send and manage messages.
 *
 * Actions:
 *   send_message, send_image, send_document, send_location, send_contact,
 *   send_template, send_reaction, mark_read, get_profile
 *
 * Requires:
 *   - WhatsApp Phone Number ID (WHATSAPP_PHONE_NUMBER_ID in Settings → Integrations)
 *   - WhatsApp Access Token  (WHATSAPP_ACCESS_TOKEN in Settings → Integrations)
 *
 * Setup: Meta Business Suite → WhatsApp → Get Started → create app with WhatsApp Business API.
 */
object WhatsAppTool {

    private const val API_VERSION = "v26.0"
    private const val BASE = "https://graph.facebook.com/$API_VERSION"
    private const val HTTP_CONNECT_TIMEOUT_MS = 15_000
    private const val HTTP_READ_TIMEOUT_MS = 30_000
    private val mediaClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()

    fun semanticUiAvailable(): Boolean = TierToolGate.filter(SemanticUITool.getToolDefinitions())
        .any { it.name == "semantic_ui" }

    fun fallbackRefusalMessage(action: String, semanticUiAvailable: Boolean): String =
        "Cloud API unconfigured; fallback sends messages only. '$action' unavailable. " +
            if (semanticUiAvailable) {
                "Open WhatsApp via app_manager_tool, then use semantic_ui."
            } else {
                "Open WhatsApp via app_manager_tool for screen automation."
            }

    fun getToolDefinitions(): List<ToolDefinition> {
        val semanticUiAvailable = semanticUiAvailable()
        val description = "WhatsApp uses the Meta Cloud API, Termux Baileys bridge, or an on-device text-message fallback. " +
            "Cloud API actions include send_message, send_image, send_document, send_location, send_contact, " +
            "send_template, send_reaction, mark_read, and get_profile." +
            (if (semanticUiAvailable) " Use semantic_ui for on-device screen automation." else "") +
            " Requires WhatsApp Phone Number ID and Access Token in Settings → Integrations."
        return listOf(
            ToolDefinition(
                name = "whatsapp",
                description = description,
                parameters = listOf(
                    // Each action asks only for what it uses: the dispatch below reads exactly these keys, so a
                    // schema that demanded them all would refuse an action for a parameter it does not read.
                    ToolParameter(
                        "action", "string",
                        "One of: send_message, send_file, send_image, send_document, send_location, " +
                            "send_contact, send_template, send_reaction, mark_read, get_profile.",
                        required = true,
                        allowedValues = listOf(
                            "send_message", "send_file", "send_image", "send_document", "send_location",
                            "send_contact", "send_template", "send_reaction", "mark_read", "get_profile"
                        )
                    ),
                    ToolParameter("file_path", "string", "Local workspace photo, video, or document for send_file.", required = false,
                        requiredForActions = listOf("send_file")),
                    ToolParameter("transport", "string", "auto, cloud or bridge. Bridge supports own-chat send_message only.", required = false),
                    ToolParameter("to", "string", "Recipient's WhatsApp number in international format e.g. 201012345678.", required = false,
                        requiredForActions = listOf(
                            "send_message", "send_file", "send_image", "send_document", "send_location",
                            "send_contact", "send_template", "send_reaction"
                        )),
                    ToolParameter("message", "string", "Text body for send_message.", required = false,
                        requiredForActions = listOf("send_message")),
                    ToolParameter("message_id", "string", "Message ID for mark_read / send_reaction.", required = false,
                        requiredForActions = listOf("mark_read", "send_reaction")),
                    ToolParameter("emoji", "string", "Reaction emoji for send_reaction e.g. '❤️'.", required = false,
                        requiredForActions = listOf("send_reaction")),
                    ToolParameter("image_url", "string", "Public image URL for send_image.", required = false,
                        requiredForActions = listOf("send_image")),
                    ToolParameter("image_caption", "string", "Caption for send_image.", required = false),
                    ToolParameter("document_url", "string", "Public document URL for send_document.", required = false,
                        requiredForActions = listOf("send_document")),
                    ToolParameter("document_name", "string", "Filename for send_document.", required = false),
                    ToolParameter("document_caption", "string", "Caption for send_document.", required = false),
                    ToolParameter("latitude", "string", "Latitude for send_location.", required = false,
                        requiredForActions = listOf("send_location")),
                    ToolParameter("longitude", "string", "Longitude for send_location.", required = false,
                        requiredForActions = listOf("send_location")),
                    ToolParameter("location_name", "string", "Location name for send_location.", required = false),
                    ToolParameter("location_address", "string", "Location address for send_location.", required = false),
                    ToolParameter("contact_name", "string", "Contact display name for send_contact.", required = false,
                        requiredForActions = listOf("send_contact")),
                    ToolParameter("contact_phone", "string", "Contact phone for send_contact.", required = false,
                        requiredForActions = listOf("send_contact")),
                    ToolParameter("template_name", "string", "Template name for send_template.", required = false,
                        requiredForActions = listOf("send_template")),
                    ToolParameter("template_lang", "string", "Template language code e.g. 'en_US' (default 'en').", required = false),
                    ToolParameter("template_params", "string", "JSON array of template variable values e.g. '[\"John\",\"order123\"]'.", required = false)
                )
            )
        )
    }

    suspend fun execute(
        phoneNumberId: String?, accessToken: String?, bridgeUrl: String?, bridgeApiKey: String?, args: Map<String, String>,
        scopePath: String? = null, gate: ConfirmationGate? = null
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val action = args["action"] ?: return@withContext ToolExecutionResult("action is required.", isError = true)
        val transport = args["transport"] ?: "auto"
        if (transport !in setOf("auto", "cloud", "bridge")) return@withContext ToolExecutionResult("Unknown transport.", isError = true)

        if (action == "send_file") {
            if (transport == "bridge" || phoneNumberId.isNullOrBlank() || accessToken.isNullOrBlank())
                return@withContext ToolExecutionResult("Configure WhatsApp Business Cloud API for local attachments.", true)
            return@withContext sendLocalFile(phoneNumberId, accessToken, args, scopePath, gate)
        }

        // 1. Primary Path: Cloud API
        if (transport != "bridge" && !phoneNumberId.isNullOrBlank() && !accessToken.isNullOrBlank()) {
            return@withContext executeCloud(phoneNumberId, accessToken, action, args)
        }

        // 2. Fallback 1: WhatsAppBridgeService IPC
        if (transport != "cloud" && !bridgeUrl.isNullOrBlank() && !bridgeApiKey.isNullOrBlank()) {
            return@withContext executeBridge(bridgeUrl, bridgeApiKey, action, args)
        }

        if (transport != "auto") return@withContext ToolExecutionResult("$transport transport is not configured.", isError = true)

        // 3. Fallback 2: OmniAccessibilityService UI Automation
        return@withContext executeAccessibility(action, args)
    }

    private suspend fun sendLocalFile(
        phoneNumberId: String, token: String, args: Map<String, String>, scope: String?, gate: ConfirmationGate?
    ): ToolExecutionResult {
        val to = args["to"].orEmpty().trim().removePrefix("+")
        if (!phoneNumberId.matches(Regex("[0-9]{5,30}")) || !to.matches(Regex("[1-9][0-9]{6,14}")))
            return ToolExecutionResult("Provide a WhatsApp recipient in international format and a valid phone number ID.", true)
        val file = WorkspaceAttachment.read(scope, args["file_path"].orEmpty(), 16_000_000)
            ?: return ToolExecutionResult("Choose a readable workspace attachment up to 16 MB.", true)
        val type = when (file.mime) {
            "image/jpeg", "image/png" -> "image"
            "video/mp4", "video/3gpp" -> "video"
            "application/pdf", "text/plain", "application/msword", "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "document"
            else -> return ToolExecutionResult("WhatsApp does not support this attachment type.", true)
        }
        if (type == "image" && file.bytes.size > 5_000_000) return ToolExecutionResult("WhatsApp photos must be at most 5 MB.", true)
        val preview = "WhatsApp attachment\nSender ID: $phoneNumberId\nRecipient: +$to\n${file.summary}"
        if (gate?.request(ConfirmationKind.CONNECTED_APP_ACTION, preview, null) != true)
            return ToolExecutionResult("WhatsApp attachment was not approved.", true, retryable = false)
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("messaging_product", "whatsapp")
            .addFormDataPart("file", file.name, file.bytes.toRequestBody(file.mime.toMediaType()))
            .build()
        val request = Request.Builder().url("$BASE/$phoneNumberId/media")
            .header("Authorization", "Bearer $token").post(form).build()
        val mediaId = try {
            mediaClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return ToolExecutionResult("WhatsApp rejected the media upload (HTTP ${response.code}).", true)
                JSONObject(response.body?.string().orEmpty()).optString("id")
            }
        } catch (_: Exception) {
            return ToolExecutionResult("WhatsApp did not confirm the upload. No message was submitted.", true, retryable = false)
        }
        if (!mediaId.matches(Regex("[0-9]{5,30}")))
            return ToolExecutionResult("WhatsApp did not return a usable media ID. No message was submitted.", true)
        val media = JSONObject().put("id", mediaId).apply { if (type == "document") put("filename", file.name) }
        return postMessage(phoneNumberId, token, JSONObject().put("messaging_product", "whatsapp")
            .put("to", to).put("type", type).put(type, media))
    }

    private fun executeCloud(phoneNumberId: String, token: String, action: String, args: Map<String, String>): ToolExecutionResult {
        return when (action) {
            "send_message" -> sendMessage(phoneNumberId, token, args)
            "send_image" -> sendImage(phoneNumberId, token, args)
            "send_document" -> sendDocument(phoneNumberId, token, args)
            "send_location" -> sendLocation(phoneNumberId, token, args)
            "send_contact" -> sendContact(phoneNumberId, token, args)
            "send_template" -> sendTemplate(phoneNumberId, token, args)
            "send_reaction" -> sendReaction(phoneNumberId, token, args)
            "mark_read" -> markRead(phoneNumberId, token, args)
            "get_profile" -> getProfile(phoneNumberId, token)
            else -> ToolExecutionResult("Unknown action for Cloud API: '$action'.", isError = true)
        }
    }

    private suspend fun executeAccessibility(action: String, args: Map<String, String>): ToolExecutionResult {
        return when (action) {
            "send_message" -> {
                val to = args["to"] ?: return ToolExecutionResult("to is required.", isError = true)
                val msg = args["message"] ?: return ToolExecutionResult("message is required.", isError = true)
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(android.content.Intent.EXTRA_TEXT, msg)
                    putExtra("jid", "$to@s.whatsapp.net")
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }

                // Signal UI automation to click send via Accessibility
                val clickIntent = android.content.Intent("com.omnidev.workspace.ACCESSIBILITY_ACTION").apply {
                    putExtra("action", "click_whatsapp_send")
                    putExtra("target_package", "com.whatsapp")
                }

                val context = com.omnidev.workspace.OmniDevApp.instance.applicationContext
                try {
                    context.startActivity(intent)
                    kotlinx.coroutines.delay(1000)
                    context.sendBroadcast(clickIntent)
                    ToolExecutionResult("✅ UI Automation fallback triggered for sending message to $to")
                } catch(e: Exception) {
                    ToolExecutionResult("Fallback UI automation failed: ${e.message}", isError = true)
                }
            }
            else -> ToolExecutionResult(
                fallbackRefusalMessage(action, semanticUiAvailable()), isError = true
            )
        }
    }

    // ── Private action implementations ─────────────────────────────────────


    // ── Bridge UI Fallback (Partial via API if bridging) ──
    private fun executeBridge(bridgeUrl: String, apiKey: String, action: String, args: Map<String, String>): ToolExecutionResult {
        if (action != "send_message") return ToolExecutionResult(
            "The local Baileys bridge supports send_message only; configure Cloud API for $action.", isError = true)
        val to = args["to"]?.filter(Char::isDigit)
            ?: return ToolExecutionResult("to is required.", isError = true)
        val message = args["message"]?.takeIf { it.isNotBlank() }
            ?: return ToolExecutionResult("message is required.", isError = true)
        return try {
            val client = WhatsAppBridgeClient(bridgeUrl, apiKey)
            val owner = client.status().getString("ownerJid")
            if ("$to@s.whatsapp.net" != owner) return ToolExecutionResult(
                "The local bridge only allows sending to the linked owner's own chat.", isError = true)
            val id = java.util.UUID.randomUUID().toString()
            val result = client.send(owner, message, id)
            ToolExecutionResult("✅ Message sent via Termux bridge. ID: ${result.optString("id")}")
        } catch (e: Exception) {
            ToolExecutionResult("Baileys bridge error: ${e.message}", isError = true)
        }
    }

    private fun sendMessage(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to   = args["to"]      ?: return ToolExecutionResult("to is required.", isError = true)
        val text = args["message"] ?: return ToolExecutionResult("message is required.", isError = true)
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("recipient_type", "individual")
            .put("to", to)
            .put("type", "text")
            .put("text", JSONObject().put("preview_url", false).put("body", text))
        return postMessage(phoneNumberId, token, payload)
    }

    private fun sendImage(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to       = args["to"]          ?: return ToolExecutionResult("to is required.", isError = true)
        val imageUrl = args["image_url"]   ?: return ToolExecutionResult("image_url is required.", isError = true)
        val image = JSONObject().put("link", imageUrl)
        args["image_caption"]?.let { image.put("caption", it) }
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("recipient_type", "individual")
            .put("to", to)
            .put("type", "image")
            .put("image", image)
        return postMessage(phoneNumberId, token, payload)
    }

    private fun sendDocument(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to  = args["to"]           ?: return ToolExecutionResult("to is required.", isError = true)
        val url = args["document_url"] ?: return ToolExecutionResult("document_url is required.", isError = true)
        val doc = JSONObject().put("link", url)
        args["document_name"]?.let    { doc.put("filename", it) }
        args["document_caption"]?.let { doc.put("caption", it) }
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("recipient_type", "individual")
            .put("to", to)
            .put("type", "document")
            .put("document", doc)
        return postMessage(phoneNumberId, token, payload)
    }

    private fun sendLocation(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to  = args["to"]        ?: return ToolExecutionResult("to is required.", isError = true)
        val lat = args["latitude"]  ?: return ToolExecutionResult("latitude is required.", isError = true)
        val lon = args["longitude"] ?: return ToolExecutionResult("longitude is required.", isError = true)
        val loc = JSONObject().put("latitude", lat).put("longitude", lon)
        args["location_name"]?.let    { loc.put("name", it) }
        args["location_address"]?.let { loc.put("address", it) }
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("recipient_type", "individual")
            .put("to", to)
            .put("type", "location")
            .put("location", loc)
        return postMessage(phoneNumberId, token, payload)
    }

    private fun sendContact(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to    = args["to"]            ?: return ToolExecutionResult("to is required.", isError = true)
        val name  = args["contact_name"]  ?: return ToolExecutionResult("contact_name is required.", isError = true)
        val phone = args["contact_phone"] ?: return ToolExecutionResult("contact_phone is required.", isError = true)
        val contact = JSONObject()
            .put("name", JSONObject().put("formatted_name", name).put("first_name", name.split(" ").first()))
            .put("phones", JSONArray().put(JSONObject().put("phone", phone).put("type", "CELL")))
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("to", to)
            .put("type", "contacts")
            .put("contacts", JSONArray().put(contact))
        return postMessage(phoneNumberId, token, payload)
    }

    private fun sendTemplate(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to       = args["to"]            ?: return ToolExecutionResult("to is required.", isError = true)
        val tmplName = args["template_name"] ?: return ToolExecutionResult("template_name is required.", isError = true)
        val lang     = args["template_lang"] ?: "en"
        val template = JSONObject()
            .put("name", tmplName)
            .put("language", JSONObject().put("code", lang))
        args["template_params"]?.let { paramsJson ->
            runCatching {
                val arr = JSONArray(paramsJson)
                val components = JSONArray().put(
                    JSONObject().put("type", "body").put("parameters",
                        JSONArray().let { params ->
                            for (i in 0 until arr.length())
                                params.put(JSONObject().put("type", "text").put("text", arr.getString(i)))
                            params
                        }
                    )
                )
                template.put("components", components)
            }
        }
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("to", to)
            .put("type", "template")
            .put("template", template)
        return postMessage(phoneNumberId, token, payload)
    }

    private fun sendReaction(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val to    = args["to"]         ?: return ToolExecutionResult("to is required.", isError = true)
        val msgId = args["message_id"] ?: return ToolExecutionResult("message_id is required.", isError = true)
        val emoji = args["emoji"]      ?: return ToolExecutionResult("emoji is required.", isError = true)
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("recipient_type", "individual")
            .put("to", to)
            .put("type", "reaction")
            .put("reaction", JSONObject().put("message_id", msgId).put("emoji", emoji))
        return postMessage(phoneNumberId, token, payload)
    }

    private fun markRead(phoneNumberId: String, token: String, args: Map<String, String>): ToolExecutionResult {
        val msgId = args["message_id"] ?: return ToolExecutionResult("message_id is required.", isError = true)
        val payload = JSONObject()
            .put("messaging_product", "whatsapp")
            .put("status", "read")
            .put("message_id", msgId)
        val (code, body) = waPost("$BASE/$phoneNumberId/messages", token, payload)
        return if (code in 200..299) ToolExecutionResult("✅ Message marked as read.")
        else ToolExecutionResult("Error HTTP $code: $body", isError = true)
    }

    private fun getProfile(phoneNumberId: String, token: String): ToolExecutionResult {
        return try {
            val conn = (URL("$BASE/$phoneNumberId?fields=display_phone_number,verified_name,quality_rating").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = HTTP_CONNECT_TIMEOUT_MS
                readTimeout = HTTP_READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (conn.responseCode in 200..299) {
                val obj = JSONObject(conn.inputStream.bufferedReader().readText())
                ToolExecutionResult(
                    "ID: ${obj.optString("id")}\n" +
                    "Phone: ${obj.optString("display_phone_number")}\n" +
                    "Name: ${obj.optString("verified_name")}\n" +
                    "Quality: ${obj.optString("quality_rating")}"
                )
            } else {
                ToolExecutionResult("Error HTTP ${conn.responseCode}", isError = true)
            }
        } catch (e: Exception) {
            ToolExecutionResult("Network error: ${e.message}", isError = true)
        }
    }

    // ── HTTP helpers ────────────────────────────────────────────────────────

    private fun postMessage(phoneNumberId: String, token: String, payload: JSONObject): ToolExecutionResult {
        val (code, body) = waPost("$BASE/$phoneNumberId/messages", token, payload)
        if (code in 200..299) {
            val id = runCatching { JSONObject(body.orEmpty()).optJSONArray("messages")
                ?.optJSONObject(0)?.optString("id") }.getOrNull()
            return if (id?.startsWith("wamid.") == true) {
                ToolExecutionResult("WhatsApp accepted the message. ID: $id", verification = "WhatsApp message id=$id")
            } else ToolExecutionResult("WhatsApp did not confirm the outcome. Check the conversation before retrying.",
                true, retryable = false)
        }
        if (code == 0) return ToolExecutionResult("WhatsApp did not confirm the outcome. Check the conversation before retrying.",
            true, retryable = false)
        return try {
            val err = JSONObject(body ?: "{}").optJSONObject("error")
            ToolExecutionResult(
                "Error ${err?.optInt("code") ?: code}: ${err?.optString("message") ?: "Unknown error"}",
                isError = true
            )
        } catch (_: Exception) {
            ToolExecutionResult("Error HTTP $code", isError = true)
        }
    }

    private fun waPost(url: String, token: String, payload: JSONObject): Pair<Int, String?> = try {
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").post(body).build()
        mediaClient.newCall(request).execute().use { response -> response.code to response.body?.string() }
    } catch (_: Exception) {
        0 to null
    }
}
