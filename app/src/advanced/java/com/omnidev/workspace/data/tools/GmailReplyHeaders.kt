package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.auth.GmailAccess
import org.json.JSONObject
import java.util.Locale

internal data class GmailReplyHeaders(val to: String, val subject: String, val thread: String, val parent: String, val references: String) {
    companion object {
        private val threadId = Regex("[a-zA-Z0-9_-]{1,128}")
        private val internetId = Regex("<[A-Za-z0-9.!#$%&'*+/=?^_{}|~@-]{1,240}>")
        private val displayAddress = Regex("""[^,<>\r\n]*<([^<>\r\n]+)>""")

        fun from(response: JSONObject): GmailReplyHeaders? {
            val thread = response.optString("threadId").takeIf(threadId::matches) ?: return null
            val headers = response.optJSONObject("payload")?.optJSONArray("headers") ?: return null
            val values = buildMap {
                for (index in 0 until headers.length()) {
                    val header = headers.optJSONObject(index) ?: continue
                    val name = header.optString("name").lowercase(Locale.ROOT)
                    if (name in setOf("reply-to", "from", "subject", "message-id", "references")) {
                        if (containsKey(name)) return null
                        put(name, header.optString("value"))
                    }
                }
            }
            val address = (values["reply-to"] ?: values["from"])?.trim() ?: return null
            val to = (displayAddress.matchEntire(address)?.groupValues?.get(1) ?: address).trim()
            if (!GmailAccess.validAddress(to)) return null
            val subject = values["subject"].orEmpty()
            if (subject.length > 160 || subject.any(Char::isISOControl)) return null
            val parent = values["message-id"]?.trim()?.takeIf(internetId::matches) ?: return null
            val references = internetId.findAll(values["references"].orEmpty().takeLast(2_000))
                .map { it.value }.toList().takeLast(6).filterNot { it == parent } + parent
            return GmailReplyHeaders(to, subject, thread, parent, references.joinToString(" "))
        }
    }
}
