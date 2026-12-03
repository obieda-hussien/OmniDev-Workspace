package com.omnidev.workspace.data.tools

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** Google People versions a saved contact by its CONTACT source etag, not the enclosing Person. */
internal object ContactsUpdatePolicy {
    const val ACTION = "update_contact"
    private const val ROOT = "https://people.googleapis.com/v1/"
    private val resource = Regex("people/[A-Za-z0-9_-]{1,128}")
    private val invisible = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")

    data class Update(val resourceName: String, val draft: ContactsCreatePolicy.Draft) {
        override fun toString() = "Contact update (redacted)"
    }

    data class Snapshot(
        val resourceName: String, val sourceId: String, val etag: String,
        val displayName: String, val email: String, val emailType: String?
    ) {
        override fun toString() = "Contact version (redacted)"
    }

    fun validResource(value: String): Boolean = resource.matches(value)

    fun parse(args: Map<String, String>): Update? {
        if (args.keys != setOf("action", "resource_name", "account", "name", "email") || args["action"] != ACTION) return null
        val id = args.getValue("resource_name").takeIf(::validResource) ?: return null
        val draft = ContactsCreatePolicy.create(args.minus("resource_name") + ("action" to ContactsCreatePolicy.ACTION)) ?: return null
        return Update(id, draft)
    }

    private fun endpoint(resourceName: String, action: String) = ROOT.toHttpUrl().newBuilder()
        .addPathSegment("people")
        .addPathSegment(resourceName.also { require(validResource(it)) }.substringAfter('/') + action)
        .addQueryParameter("personFields", "metadata,names,emailAddresses")
        .addQueryParameter("sources", "READ_SOURCE_TYPE_CONTACT")

    fun getUrl(resourceName: String): String = endpoint(resourceName, "").build().toString()

    fun updateUrl(resourceName: String) = endpoint(resourceName, ":updateContact")
        .addQueryParameter("updatePersonFields", "names,emailAddresses").build()

    private fun single(values: JSONArray?): JSONObject? = values?.takeIf { it.length() == 1 }?.optJSONObject(0)

    fun snapshot(person: JSONObject, requested: String): Snapshot? {
        if (!validResource(requested) || person.optString("resourceName") != requested) return null
        val source = single(person.optJSONObject("metadata")?.optJSONArray("sources")) ?: return null
        if (source.optString("type") != "CONTACT") return null
        val id = safe(source.opt("id") as? String, 256) ?: return null
        val etag = safe(source.opt("etag") as? String, 512) ?: return null
        val name = single(person.optJSONArray("names")) ?: return null
        val displayName = safe(name.opt("displayName") as? String ?: name.opt("givenName") as? String, 160) ?: return null
        val address = single(person.optJSONArray("emailAddresses")) ?: return null
        val email = ContactsReadPolicy.address(address.opt("value") as? String) ?: return null
        val rawType = address.opt("type") as? String
        val type = if (rawType.isNullOrEmpty()) null else safe(rawType, 80) ?: return null
        return Snapshot(requested, id, etag, displayName, email, type)
    }

    private fun safe(value: String?, limit: Int): String? = value?.takeIf {
        it.isNotBlank() && it.length <= limit && !invisible.containsMatchIn(it)
    }

    fun payload(update: Update, before: Snapshot): JSONObject {
        require(update.resourceName == before.resourceName)
        val body = ContactsCreatePolicy.payload(update.draft).put("resourceName", update.resourceName)
            .put("metadata", JSONObject().put("sources", JSONArray().put(JSONObject()
                .put("type", "CONTACT").put("id", before.sourceId).put("etag", before.etag))))
        if (before.emailType != null) body.getJSONArray("emailAddresses").getJSONObject(0).put("type", before.emailType)
        return body
    }

    fun confirmed(receipt: JSONObject, update: Update, before: Snapshot): Boolean {
        val after = snapshot(receipt, update.resourceName) ?: return false
        return after.sourceId == before.sourceId && after.email == update.draft.email &&
            after.emailType == before.emailType &&
            receipt.optJSONArray("names")?.optJSONObject(0)?.optString("givenName") == update.draft.name
    }
}
