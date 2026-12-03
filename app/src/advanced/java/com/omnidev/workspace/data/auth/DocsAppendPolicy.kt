package com.omnidev.workspace.data.auth

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal object DocsAppendPolicy {
    const val WRITE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val MAX_TEXT = 1_200
    private val allowedExtraScopes = setOf(GoogleEditorPolicy.EMAIL_SCOPE, "email", "openid")

    data class Target(val id: String, val title: String, val revision: String)
    data class Creation(val outcome: Outcome, val id: String? = null)
    enum class Outcome { NOT_APPROVED, CONFIRMED, UNVERIFIED }

    fun acceptScopes(scopes: Collection<String>): Boolean = WRITE_SCOPE in scopes &&
        (GoogleEditorPolicy.EMAIL_SCOPE in scopes || "email" in scopes) &&
        scopes.all { it == WRITE_SCOPE || it in allowedExtraScopes }

    fun validText(text: String): Boolean {
        if (text.isBlank() || text.length > MAX_TEXT) return false
        var offset = 0
        while (offset < text.length) {
            val point = text.codePointAt(offset)
            val type = Character.getType(point)
            if (point != '\n'.code && (Character.isISOControl(point) || type == Character.FORMAT.toInt() ||
                    type == Character.PRIVATE_USE.toInt() || type == Character.SURROGATE.toInt() ||
                    type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt() ||
                    type == Character.UNASSIGNED.toInt())) return false
            offset += Character.charCount(point)
        }
        return true
    }

    fun validTitle(title: String): Boolean = title.length <= 140 && '\n' !in title && validText(title)

    suspend fun create(
        title: String, approve: suspend (String) -> Boolean, post: suspend (JSONObject) -> JSONObject
    ): Creation {
        require(validTitle(title))
        if (!approve("Create one blank Google Docs document. Title:\n$title")) {
            return Creation(Outcome.NOT_APPROVED)
        }
        return try {
            val response = post(JSONObject().put("title", title))
            val id = response.optString("documentId")
            if (GoogleEditorPolicy.resourceId(id) && response.optString("title") == title) {
                Creation(Outcome.CONFIRMED, id)
            } else Creation(Outcome.UNVERIFIED)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Creation(Outcome.UNVERIFIED)
        }
    }

    fun selectedDocument(id: String, response: JSONObject): Target? {
        if (!GoogleEditorPolicy.resourceId(id) || response.optString("documentId") != id) return null
        val revision = response.optString("revisionId").takeIf {
            it.isNotBlank() && it.length <= 500 && it.none(Char::isISOControl)
        } ?: return null
        val title = response.optString("title").take(140).map {
            if (it.isISOControl() || Character.getType(it) in setOf(
                    Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt()
                )) ' ' else it
        }.joinToString("").ifBlank { "Untitled document" }
        return Target(id, title, revision)
    }

    suspend fun submit(
        target: Target,
        text: String,
        approve: suspend (String) -> Boolean,
        post: suspend (JSONObject) -> JSONObject
    ): Outcome {
        require(validText(text))
        val preview = "Append exactly this text to the end of the first tab:\n" +
            "Document: ${target.title}\nDocument ID: ${target.id}\n\nText to append:\n$text"
        if (!approve(preview)) return Outcome.NOT_APPROVED
        val request = JSONObject().put("writeControl", JSONObject().put("requiredRevisionId", target.revision))
            .put("requests", JSONArray().put(JSONObject().put("insertText", JSONObject()
                .put("endOfSegmentLocation", JSONObject()).put("text", text))))
        return try {
            if (confirms(target, post(request))) Outcome.CONFIRMED else Outcome.UNVERIFIED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Outcome.UNVERIFIED
        }
    }

    fun confirms(target: Target, response: JSONObject): Boolean =
        response.optString("documentId") == target.id &&
            response.optJSONArray("replies")?.length() == 1 &&
            response.optJSONArray("replies")?.optJSONObject(0) != null &&
            response.optJSONObject("writeControl")?.optString("requiredRevisionId")?.isNotBlank() == true
}
