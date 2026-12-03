package com.omnidev.workspace.data.tools

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import org.json.JSONObject

internal object FormsDraftPolicy {
    const val TOOL = "google_forms_write"
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
    private val formsUrl = HttpUrl.Builder().scheme("https").host("forms.googleapis.com")
        .addPathSegments("v1/forms").build()
    val createUrl: HttpUrl = formsUrl.newBuilder().addQueryParameter("unpublished", "true").build()
    private val formId = Regex("[A-Za-z0-9_-]{1,128}")

    fun title(raw: String?): String? = raw?.takeIf {
        it.length in 1..200 && it.isNotBlank() && it == it.trim() && it.none { ch ->
            ch.isISOControl() || Character.getType(ch) in setOf(
                Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt()
            )
        }
    }

    fun body(title: String): JSONObject = JSONObject().put("info", JSONObject()
        .put("title", requireNotNull(title(title))))

    fun readbackUrl(id: String): HttpUrl {
        require(formId.matches(id))
        return formsUrl.newBuilder().addPathSegment(id)
            .addQueryParameter("fields", "formId,info(title),publishSettings").build()
    }

    fun createdId(reply: JSONObject, title: String): String? =
        reply.optString("formId").takeIf {
            formId.matches(it) && reply.optJSONObject("info")?.opt("title") == title
        }

    fun needsReadback(reply: JSONObject): Boolean {
        val state = reply.optJSONObject("publishSettings")?.optJSONObject("publishState")
        // Any explicit positive contradicts the required original outcome: don't turn it into success.
        return state?.opt("isPublished") != true && state?.opt("isAcceptingResponses") != true &&
            (state?.opt("isPublished") != false || state.opt("isAcceptingResponses") != false)
    }

    fun verified(reply: JSONObject, id: String, title: String): Boolean {
        val state = reply.optJSONObject("publishSettings")?.optJSONObject("publishState")
        return createdId(reply, title) == id && state?.opt("isPublished") == false &&
            state.opt("isAcceptingResponses") == false
    }

    sealed interface Outcome {
        data class Created(val id: String) : Outcome
        data object PermissionRequired : Outcome
        data object NotApproved : Outcome
        data object Unverified : Outcome
    }

    suspend fun execute(
        grant: suspend () -> String?, approve: suspend () -> Boolean,
        createOnce: suspend (String) -> String
    ): Outcome = try {
        val generation = grant()
        when {
            generation == null -> Outcome.PermissionRequired
            !approve() -> Outcome.NotApproved
            else -> Outcome.Created(createOnce(generation))
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Outcome.Unverified
    }
}
