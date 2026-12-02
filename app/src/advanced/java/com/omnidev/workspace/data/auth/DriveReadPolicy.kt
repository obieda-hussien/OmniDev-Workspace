package com.omnidev.workspace.data.auth

internal object DriveReadPolicy {
    const val READ_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"

    private val identityScopes = setOf(EMAIL_SCOPE, "email", "openid")
    private val fileId = Regex("[A-Za-z0-9_-]{1,128}")
    private val email = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,63}")

    fun validEmail(input: String) = input.length <= 254 && email.matches(input)

    fun acceptScopes(scopes: Collection<String>): Boolean =
        READ_SCOPE in scopes && (EMAIL_SCOPE in scopes || "email" in scopes) &&
            scopes.all { it == READ_SCOPE || it in identityScopes }

    fun query(filename: String): String? {
        val term = filename.trim()
        if (term.isEmpty() || filename.length > 256 || filename.any(Char::isISOControl)) return null
        return "trashed = false and name contains '${term.replace("\\", "\\\\").replace("'", "\\'")}'"
    }

    fun acceptId(id: String) = fileId.matches(id)

    fun mode(mimeType: String): String? = when (mimeType) {
        "application/vnd.google-apps.document" -> "export"
        "text/plain", "text/csv", "text/markdown", "application/json" -> "media"
        else -> null
    }
}
