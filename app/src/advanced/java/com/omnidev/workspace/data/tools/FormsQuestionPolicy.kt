package com.omnidev.workspace.data.tools

import org.json.JSONArray
import org.json.JSONObject

/** Exact, revision-bound deletion of one standalone text question from an unpublished form. */
internal object FormsQuestionPolicy {
    private val safeId = Regex("[A-Za-z0-9_-]{1,128}")
    private const val MAX_ITEMS = 100

    data class Target(
        val formId: String, val formTitle: String, val itemId: String,
        val questionTitle: String, val revision: String, val index: Int, val itemCount: Int
    )

    fun validId(value: String) = safeId.matches(value)

    private fun unpublished(reply: JSONObject): Boolean {
        val state = reply.optJSONObject("publishSettings")?.optJSONObject("publishState") ?: return false
        return state.opt("isPublished") == false && state.opt("isAcceptingResponses") == false
    }

    fun select(reply: JSONObject, formId: String, itemId: String): Target? {
        if (!validId(formId) || !validId(itemId) || reply.opt("formId") != formId || !unpublished(reply)) return null
        val revision = (reply.opt("revisionId") as? String)?.takeIf { it.isNotBlank() && it.length <= 512 }
            ?: return null
        val formTitle = FormsDraftPolicy.title(reply.optJSONObject("info")?.opt("title") as? String) ?: return null
        val items = reply.optJSONArray("items")?.takeIf { it.length() in 1..MAX_ITEMS } ?: return null
        val matches = (0 until items.length()).filter { items.optJSONObject(it)?.opt("itemId") == itemId }
        val index = matches.singleOrNull() ?: return null
        val item = items.optJSONObject(index) ?: return null
        val question = item.optJSONObject("questionItem")?.optJSONObject("question") ?: return null
        if (question.optJSONObject("textQuestion") == null || item.has("questionGroupItem")) return null
        val questionTitle = FormsDraftPolicy.title(item.opt("title") as? String) ?: return null
        return Target(formId, formTitle, itemId, questionTitle, revision, index, items.length())
    }

    fun deleteBody(target: Target): JSONObject = JSONObject()
        .put("writeControl", JSONObject().put("requiredRevisionId", target.revision))
        .put("requests", JSONArray().put(JSONObject().put("deleteItem",
            JSONObject().put("location", JSONObject().put("index", target.index)))))

    fun verifiedDeletion(reply: JSONObject, target: Target): Boolean {
        val revision = reply.opt("revisionId") as? String ?: return false
        if (reply.opt("formId") != target.formId || !unpublished(reply) ||
            revision.isBlank() || revision == target.revision) return false
        val rawItems = reply.opt("items")
        val items = when (rawItems) {
            null -> return target.itemCount == 1 // The API omits an empty repeated field.
            is JSONArray -> rawItems
            else -> return false
        }
        return items.length() == target.itemCount - 1 && (0 until items.length()).all {
            val item = items.optJSONObject(it) ?: return@all false
            val id = item.opt("itemId") as? String ?: return@all false
            validId(id) && id != target.itemId
        }
    }
}
