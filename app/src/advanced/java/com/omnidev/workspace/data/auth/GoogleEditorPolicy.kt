package com.omnidev.workspace.data.auth

import java.util.Locale

internal enum class GoogleEditorService(val label: String, val host: String, val path: String, val scope: String) {
    DOCS("Google Docs", "docs.googleapis.com", "v1/documents", "https://www.googleapis.com/auth/documents.readonly"),
    SHEETS("Google Sheets", "sheets.googleapis.com", "v4/spreadsheets", "https://www.googleapis.com/auth/spreadsheets.readonly"),
    SLIDES("Google Slides", "slides.googleapis.com", "v1/presentations", "https://www.googleapis.com/auth/presentations.readonly")
}

internal object GoogleEditorPolicy {
    const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
    const val MAX_CELLS = 200
    private val id = Regex("[A-Za-z0-9_-]{1,128}")
    private val bounds = Regex("([A-Z]{1,3})([1-9][0-9]{0,6})(?::([A-Z]{1,3})([1-9][0-9]{0,6}))?")

    fun acceptScopes(service: GoogleEditorService, scopes: Collection<String>): Boolean =
        service.scope in scopes && (EMAIL_SCOPE in scopes || "email" in scopes) &&
            scopes.all { it == service.scope || it in setOf(EMAIL_SCOPE, "email", "openid") }

    fun resourceId(input: String) = id.matches(input)

    fun range(input: String, sheet: String?): String? {
        if (input.length > 22) return null
        val cellRange = input.uppercase(Locale.ROOT)
        val match = bounds.matchEntire(cellRange) ?: return null
        val (column, row, lastColumn, lastRow) = match.destructured
        val rows = lastRow.ifEmpty { row }.toInt() - row.toInt() + 1
        val columns = columnNumber(lastColumn.ifEmpty { column }) - columnNumber(column) + 1
        if (rows < 1 || columns < 1 || rows.toLong() * columns > MAX_CELLS) return null
        if (sheet == null) return cellRange
        if (sheet.isBlank() || sheet.length > 100 || sheet.any(Char::isISOControl)) return null
        return "'${sheet.replace("'", "''")}'!$cellRange"
    }

    private fun columnNumber(column: String): Int = column.fold(0) { value, ch -> value * 26 + (ch - 'A') + 1 }
}
