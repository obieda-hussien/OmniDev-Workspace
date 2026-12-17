package com.omnidev.workspace.data.tools

/**
 * Whether a failed call's query may be sent to a public web search instead.
 *
 * The rule the whole fallback rests on: a query may be re-sent only when the failing call had
 * already sent that same query off the device to a public service. This decides the remaining case
 * where a public-looking action was handed something that should never leave: a credential, an
 * address, a phone number, a file path, a URL carrying its own query, or a long opaque token.
 *
 * A rejection is not an error. The run falls through to its normal failure path, where the user gets
 * the plain sentence about what could not be reached.
 */
object FallbackQueryPolicy {

    /** Longer than any real search phrase; anything bigger is a payload, not a query. */
    const val MAX_QUERY_CHARS = 512

    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    /** A real phone number: a leading + with separators, or a bare run of nine or more digits. */
    private val PHONE = Regex("""(?<![\w+])(?:\+\d[\d ().-]{6,}\d|\d{9,})(?!\w)""")
    private val URL_WITH_QUERY = Regex("""\b(?:https?|ftp)://\S*\?\S+""", RegexOption.IGNORE_CASE)
    private val FILE_PATH = Regex("""(?:^|\s)(?:/[\w.@+-]+){2,}|(?:^|\s)[A-Za-z]:\\[^\s]+""")
    private val CREDENTIAL_WORD = Regex(
        """(?i)\b(?:bearer|authorization|api[ _-]?key|apikey|access[ _-]?token|refresh[ _-]?token|client[ _-]?secret|password|passwd|passphrase)\b"""
    )
    private val CREDENTIAL_SHAPE = Regex(
        """\b(?:sk|pk|rk|ghp|gho|ghu|ghs|github_pat|xox[abprs])[-_][A-Za-z0-9_-]{8,}|\b[A-Za-z0-9_-]{32,}\b"""
    )

    /** Why this query must stay on the device, or null when it may be re-sent. */
    fun rejection(query: String): String? {
        val value = query.trim()
        return when {
            value.isEmpty() -> "empty query"
            value.length > MAX_QUERY_CHARS -> "query too long to be a search phrase"
            EMAIL.containsMatchIn(value) -> "query carries an email address"
            URL_WITH_QUERY.containsMatchIn(value) -> "query carries a URL with its own parameters"
            FILE_PATH.containsMatchIn(value) -> "query carries a file path"
            CREDENTIAL_WORD.containsMatchIn(value) -> "query names a credential"
            CREDENTIAL_SHAPE.containsMatchIn(value) -> "query carries a credential-shaped token"
            PHONE.containsMatchIn(value) -> "query carries a phone number"
            else -> null
        }
    }

    /** True when the query may be sent to a public search. */
    fun mayLeaveDevice(query: String): Boolean = rejection(query) == null
}
