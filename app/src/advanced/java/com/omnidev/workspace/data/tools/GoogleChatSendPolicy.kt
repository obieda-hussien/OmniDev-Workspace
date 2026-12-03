package com.omnidev.workspace.data.tools

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import org.json.JSONObject
import java.util.UUID

internal object GoogleChatSendPolicy {
    const val SEND = "https://www.googleapis.com/auth/chat.messages.create"
    const val READ_TARGET = "https://www.googleapis.com/auth/chat.spaces.readonly"
    const val EMAIL = "https://www.googleapis.com/auth/userinfo.email"
    val scopes = setOf(SEND, READ_TARGET, EMAIL)
    private val id = Regex("[A-Za-z0-9_-]{1,128}")
    private val messageId = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,255}")

    fun spaceId(resource: String?) = resource?.takeIf { it.startsWith("spaces/") }
        ?.removePrefix("spaces/")?.takeIf(id::matches)

    fun text(value: String?): String? = value?.takeIf {
        it.length in 1..1000 && it.isNotBlank() && it == it.trim() && it.none { c ->
            c == '<' || c == '>' || c.isISOControl() ||
                Character.getType(c) in setOf(Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt())
        }
    }

    fun spaceUrl(resource: String): HttpUrl = base(resource)
        .addQueryParameter("fields", "name,displayName,spaceType").build()

    fun messageUrl(resource: String, requestId: UUID? = null): HttpUrl =
        base(resource).addPathSegment("messages").addQueryParameter("fields", "name,text,space(name)")
            .apply { requestId?.let { addQueryParameter("requestId", it.toString()) } }.build()

    private fun base(resource: String) = HttpUrl.Builder().scheme("https").host("chat.googleapis.com")
        .addPathSegments("v1/spaces").addPathSegment(requireNotNull(spaceId(resource)))

    fun namedSpace(value: JSONObject, target: String): String? =
        value.optString("displayName").takeIf {
            spaceId(target) != null && value.optString("name") == target &&
                value.optString("spaceType") == "SPACE" && it.length <= 128 && text(it) != null
        }

    fun body(message: String) = JSONObject().put("text", requireNotNull(text(message)))

    fun receipt(value: JSONObject, space: String, sent: String): String? {
        if (spaceId(space) == null || value.optString("text") != sent) return null
        val reportedSpace = value.optJSONObject("space")
        if (reportedSpace != null && reportedSpace.optString("name") != space) return null
        return value.optString("name").takeIf {
            val prefix = "$space/messages/"
            it.startsWith(prefix) && messageId.matches(it.removePrefix(prefix))
        }
    }

    sealed interface Outcome {
        data class Sent(val id: String) : Outcome
        data object PermissionRequired : Outcome
        data object Unavailable : Outcome
        data object NotApproved : Outcome
        data object Unverified : Outcome
    }

    suspend fun execute(
        generation: suspend () -> String?,
        target: suspend (String) -> String,
        approve: suspend (String) -> Boolean,
        sendOnce: suspend (String, String) -> String
    ): Outcome {
        val binding: String
        val label: String
        try {
            binding = generation() ?: return Outcome.PermissionRequired
            label = target(binding)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return Outcome.Unavailable
        }
        if (!approve(label)) return Outcome.NotApproved
        return try {
            Outcome.Sent(sendOnce(binding, label))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Outcome.Unverified
        }
    }
}
