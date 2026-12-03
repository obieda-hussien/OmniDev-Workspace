package com.omnidev.workspace.data.auth

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.util.Locale

/** One bounded overwrite of explicitly selected cells. Values are sent as RAW, never USER_ENTERED. */
internal object SheetsWritePolicy {
    const val MAX_CELLS = 20
    const val MAX_CELL_TEXT = 120
    private const val MAX_JSON = 3_000
    private val rawNumber = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")
    private val a1 = Regex("([A-Z]{1,3})([1-9][0-9]{0,6})(?::([A-Z]{1,3})([1-9][0-9]{0,6}))?")

    enum class Outcome { NOT_APPROVED, CONFIRMED, UNVERIFIED }

    data class Creation(val outcome: Outcome, val bookId: String? = null, val tab: String? = null)

    suspend fun create(
        title: String, approve: suspend (String) -> Boolean, post: suspend (JSONObject) -> JSONObject
    ): Creation {
        require(DocsAppendPolicy.validTitle(title))
        if (!approve("Create one blank Google spreadsheet in the selected account. Title:\n$title")) {
            return Creation(Outcome.NOT_APPROVED)
        }
        return try {
            val response = post(JSONObject().put("properties", JSONObject().put("title", title)))
            val id = response.optString("spreadsheetId")
            val tabs = response.optJSONArray("sheets")
            val tab = tabs?.takeIf { it.length() == 1 }?.optJSONObject(0)
                ?.optJSONObject("properties")?.optString("title").orEmpty()
            if (GoogleEditorPolicy.resourceId(id) &&
                response.optJSONObject("properties")?.optString("title") == title && validTab(tab)) {
                Creation(Outcome.CONFIRMED, id, tab)
            } else Creation(Outcome.UNVERIFIED)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Creation(Outcome.UNVERIFIED)
        }
    }

    data class Change(
        val range: String, val rowStart: Int, val rowEnd: Int, val columnStart: Int, val columnEnd: Int,
        val values: List<List<Any>>
    ) {
        val rows: Int get() = rowEnd - rowStart
        val columns: Int get() = columnEnd - columnStart
        val cells: Int get() = rows * columns
    }

    data class Target(
        val bookId: String, val bookTitle: String, val sheetId: Int, val sheetTitle: String, val change: Change
    )

    fun parse(range: String, payload: String): Change? {
        if (range.length > 22 || payload.length > MAX_JSON || !isBoundedMatrixSyntax(payload)) return null
        val canonical = range.uppercase(Locale.ROOT)
        val (left, top, right, bottom) = a1.matchEntire(canonical)?.destructured ?: return null
        val colStart = column(left) - 1
        val colEnd = column(right.ifEmpty { left })
        val rowStart = top.toInt() - 1
        val rowEnd = bottom.ifEmpty { top }.toInt()
        val rows = rowEnd - rowStart
        val columns = colEnd - colStart
        if (rows < 1 || columns < 1 || rows.toLong() * columns > MAX_CELLS) return null
        val values = try {
            val array = Json.parseToJsonElement(payload) as? JsonArray ?: return null
            if (array.size != rows) return null
            array.map { element ->
                val row = (element as? JsonArray)?.takeIf { it.size == columns } ?: return null
                row.map {
                    val literal = it as? JsonPrimitive ?: return null
                    when {
                        literal.isString -> boundedText(literal.content) ?: return null
                        literal.content == "true" -> true
                        literal.content == "false" -> false
                        else -> exactNumber(literal.content) ?: return null
                    }
                }
            }
        } catch (_: Exception) {
            return null
        }
        return Change(canonical, rowStart, rowEnd, colStart, colEnd, values)
    }

    fun validTab(title: String): Boolean = title.length <= 100 &&
        '\n' !in title && DocsAppendPolicy.validText(title)

    fun select(id: String, tab: String, change: Change, metadata: JSONObject): Target? {
        if (!GoogleEditorPolicy.resourceId(id) || metadata.optString("spreadsheetId") != id || !validTab(tab)) return null
        val sheets = metadata.optJSONArray("sheets") ?: return null
        val properties = (0 until sheets.length()).asSequence()
            .mapNotNull { sheets.optJSONObject(it)?.optJSONObject("properties") }
            .filter { it.optString("title") == tab }.toList().singleOrNull() ?: return null
        if (properties.optString("sheetType") != "GRID") return null
        val sheetId = properties.optInt("sheetId", -1).takeIf { it >= 0 } ?: return null
        val size = properties.optJSONObject("gridProperties") ?: return null
        if (change.rowEnd > size.optInt("rowCount") || change.columnEnd > size.optInt("columnCount")) return null
        val title = metadata.optJSONObject("properties")?.optString("title").orEmpty()
            .take(160).takeIf { '\n' !in it && DocsAppendPolicy.validText(it) } ?: "(title unavailable)"
        return Target(id, title, sheetId, tab, change)
    }

    suspend fun submit(
        target: Target, approve: suspend (String) -> Boolean, send: suspend (JSONObject) -> JSONObject
    ): Outcome {
        val values = JSONArray().also { array -> target.change.values.forEach { array.put(JSONArray(it)) } }
        val preview = "Overwrite ${target.change.cells} cells in Google Sheets with raw values. Existing values may be replaced.\n" +
            "Spreadsheet: ${target.bookTitle}\nSpreadsheet ID: ${target.bookId}\n" +
            "Tab: ${target.sheetTitle}\nRange: ${target.change.range}\nValues (by row):\n" +
            (0 until values.length()).joinToString("\n") { values.getJSONArray(it).toString() }
        if (!approve(preview)) return Outcome.NOT_APPROVED
        val grid = JSONObject().put("sheetId", target.sheetId)
            .put("startRowIndex", target.change.rowStart).put("endRowIndex", target.change.rowEnd)
            .put("startColumnIndex", target.change.columnStart).put("endColumnIndex", target.change.columnEnd)
        val item = JSONObject().put("dataFilter", JSONObject().put("gridRange", grid))
            .put("majorDimension", "ROWS").put("values", values)
        val request = JSONObject().put("valueInputOption", "RAW").put("includeValuesInResponse", true)
            .put("responseValueRenderOption", "UNFORMATTED_VALUE").put("data", JSONArray().put(item))
        return try {
            if (confirms(target, send(request))) Outcome.CONFIRMED else Outcome.UNVERIFIED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Outcome.UNVERIFIED
        }
    }

    fun confirms(target: Target, response: JSONObject): Boolean {
        if (response.optString("spreadsheetId") != target.bookId || response.optInt("totalUpdatedSheets") != 1) return false
        val responses = response.optJSONArray("responses")?.takeIf { it.length() == 1 } ?: return false
        val result = responses.optJSONObject(0) ?: return false
        val filter = result.optJSONObject("dataFilter") ?: return false
        val grid = filter.optJSONObject("gridRange") ?: return false
        val expected = target.change
        if (filter.length() != 1 || grid.optInt("sheetId", -1) != target.sheetId ||
            grid.optInt("startRowIndex", 0) != expected.rowStart || grid.optInt("endRowIndex", -1) != expected.rowEnd ||
            grid.optInt("startColumnIndex", 0) != expected.columnStart ||
            grid.optInt("endColumnIndex", -1) != expected.columnEnd ||
            result.optInt("updatedRows") != expected.rows || result.optInt("updatedColumns") != expected.columns ||
            result.optInt("updatedCells") != expected.cells) return false
        val values = result.optJSONObject("updatedData")?.optJSONArray("values") ?: return false
        return matrix(values, expected.rows, expected.columns) == expected.values
    }

    private fun matrix(array: JSONArray, rows: Int, columns: Int): List<List<Any>>? {
        if (array.length() != rows) return null
        return (0 until rows).map { row ->
            val values = array.optJSONArray(row)?.takeIf { it.length() == columns } ?: return null
            (0 until columns).map { col ->
                when (val value = values.opt(col)) {
                    is String -> boundedText(value) ?: return null
                    is Boolean -> value
                    is Number -> exactNumber(value.toString()) ?: return null
                    else -> return null
                }
            }
        }
    }

    private fun isBoundedMatrixSyntax(input: String): Boolean {
        var depth = 0
        var quoted = false
        var escaped = false
        for (ch in input) {
            if (quoted) {
                if (escaped) escaped = false
                else when (ch) {
                    '\\' -> escaped = true
                    '"' -> quoted = false
                }
            } else when (ch) {
                '"' -> quoted = true
                '[' -> if (++depth > 2) return false
                ']' -> if (--depth < 0) return false
                '{', '}' -> return false
            }
        }
        return depth == 0 && !quoted
    }

    private fun boundedText(value: String): String? = value.takeIf {
        it.isNotEmpty() && it.length <= MAX_CELL_TEXT && '\n' !in it && DocsAppendPolicy.validText("x$it")
    }

    private fun exactNumber(number: String): Double? {
        if (number.length > 40 || !rawNumber.matches(number)) return null
        val value = number.toDoubleOrNull() ?: return null
        if (!value.isFinite() || kotlin.math.abs(value) > 9_007_199_254_740_991.0) return null
        val decimal = number.toBigDecimalOrNull() ?: return null
        return value.takeIf { decimal.compareTo(BigDecimal.valueOf(it)) == 0 }
            ?.let { if (it == 0.0) 0.0 else it }
    }

    private fun column(letter: String): Int = letter.fold(0) { value, ch -> value * 26 + (ch - 'A') + 1 }
}
