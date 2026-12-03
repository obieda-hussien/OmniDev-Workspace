package com.omnidev.workspace.data.tools

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

internal enum class ContactsCreateOutcome { NOT_APPROVED, DUPLICATE_OR_INCONCLUSIVE, UNVERIFIED, CONFIRMED }

/** Create only; no caller-supplied masks, query operators, endpoints, or extra fields. */
internal object ContactsCreatePolicy {
    const val ACTION = "create_contact"
    private const val MATCH_LIMIT = 30
    private const val DOMAIN = "https://people.googleapis.com/v1/"
    private val invisible = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")
    private val personId = Regex("people/[A-Za-z0-9_-]{1,128}")
    val endpoint = "${DOMAIN}people:createContact".toHttpUrl().newBuilder()
        .addQueryParameter("personFields", "names,emailAddresses")
        .addQueryParameter("sources", "READ_SOURCE_TYPE_CONTACT").build()

    data class Draft(val account: String, val name: String, val email: String) {
        override fun toString() = "Contact draft (redacted)"
    }

    fun create(args: Map<String, String>): Draft? {
        if (args.keys != setOf("action", "account", "name", "email") || args["action"] != ACTION) return null
        val account = ContactsReadPolicy.address(args["account"]) ?: return null
        val rawName = args["name"] ?: return null
        if (rawName.length > 80 || invisible.containsMatchIn(rawName)) return null
        val name = rawName.trim().takeIf { value -> value.any(Char::isLetterOrDigit) } ?: return null
        val rawEmail = args["email"] ?: return null
        if (invisible.containsMatchIn(rawEmail)) return null
        val email = ContactsReadPolicy.address(rawEmail) ?: return null
        return Draft(account, name, email)
    }

    fun payload(draft: Draft) = JSONObject()
        .put("names", JSONArray().put(JSONObject().put("givenName", draft.name)))
        .put("emailAddresses", JSONArray().put(JSONObject().put("value", draft.email)))

    fun duplicateUrl(email: String): String = "${DOMAIN}people:searchContacts".toHttpUrl().newBuilder()
        .addQueryParameter("query", email)
        .addQueryParameter("readMask", "emailAddresses")
        .addQueryParameter("sources", "READ_SOURCE_TYPE_CONTACT")
        .addQueryParameter("pageSize", MATCH_LIMIT.toString())
        .build().toString()

    /** Google's search is a bounded, best-effort de-duplication check, never exposed to the agent. */
    fun clearToCreate(response: JSONObject, draft: Draft): Boolean {
        if (!response.has("results")) return true
        val results = response.optJSONArray("results") ?: return false
        if (results.length() >= MATCH_LIMIT) return false
        for (i in 0 until results.length()) {
            val person = results.optJSONObject(i)?.optJSONObject("person") ?: return false
            if (!person.has("emailAddresses")) continue
            val emails = person.optJSONArray("emailAddresses") ?: return false
            for (j in 0 until emails.length()) {
                val address = emails.optJSONObject(j)?.optString("value") ?: return false
                if (ContactsReadPolicy.address(address) == draft.email) return false
            }
        }
        return true
    }

    fun confirmed(response: JSONObject, draft: Draft): Boolean {
        if (!personId.matches(response.optString("resourceName"))) return false
        val names = response.optJSONArray("names") ?: return false
        val addresses = response.optJSONArray("emailAddresses") ?: return false
        return names.length() == 1 && addresses.length() == 1 &&
            names.optJSONObject(0)?.optString("givenName") == draft.name &&
            ContactsReadPolicy.address(addresses.optJSONObject(0)?.optString("value")) == draft.email
    }
}
