package com.omnidev.workspace.data.tools

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import org.json.JSONObject

internal object SlidesCreatePolicy {
    const val TOOL = "google_slides_write"
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"

    val createUrl: HttpUrl = HttpUrl.Builder().scheme("https").host("slides.googleapis.com")
        .addPathSegments("v1/presentations").addQueryParameter("fields", "presentationId,title").build()

    private val presentationId = Regex("[A-Za-z0-9_-]{1,128}")
    private val hiddenTypes = setOf(Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt())

    fun title(raw: String?): String? = raw?.takeIf {
        it.length in 1..200 && it.isNotBlank() && it == it.trim() &&
            it.none { ch -> ch.isISOControl() || Character.getType(ch) in hiddenTypes }
    }

    fun body(title: String): JSONObject = JSONObject().put("title", requireNotNull(title(title)))

    fun createdId(reply: JSONObject, title: String): String? =
        (reply.opt("presentationId") as? String)?.takeIf { presentationId.matches(it) && reply.opt("title") == title }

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
