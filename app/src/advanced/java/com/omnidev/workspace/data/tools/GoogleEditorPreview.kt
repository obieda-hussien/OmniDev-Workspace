package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.auth.GoogleEditorPolicy
import com.omnidev.workspace.data.auth.GoogleEditorService
import org.json.JSONArray
import org.json.JSONObject

internal object GoogleEditorPreview {
    private const val MAX_CHARS = 10_000
    private const val MAX_ROWS = GoogleEditorPolicy.MAX_CELLS
    private const val MAX_SLIDES = 15
    private const val MAX_DEPTH = 6
    private const val MAX_ELEMENTS = 1_000

    fun render(service: GoogleEditorService, document: JSONObject): String {
        val preview = Preview()
        val title = document.opt("title") as? String
        if (!title.isNullOrBlank()) preview.add(title.take(200) + "\n")
        when (service) {
            GoogleEditorService.DOCS -> paragraphs(document.optJSONObject("body")?.optJSONArray("content"), preview, 0)
            GoogleEditorService.SHEETS -> cells(document.optJSONArray("values"), preview)
            GoogleEditorService.SLIDES -> {
                val slides = document.optJSONArray("slides")
                if (slides != null && slides.length() > MAX_SLIDES) preview.truncated = true
                slides.visit(preview, MAX_SLIDES) { i, slide ->
                    preview.add("\nSlide ${i + 1}:\n")
                    slide.optJSONArray("pageElements").visit(preview) { _, element ->
                        val text = element.optJSONObject("shape")?.optJSONObject("text")?.optJSONArray("textElements")
                        textRuns(text, preview)
                    }
                }
            }
        }
        return preview.result()
    }

    private fun paragraphs(content: JSONArray?, preview: Preview, depth: Int) {
        if (depth > MAX_DEPTH) {
            preview.truncated = true
            return
        }
        content.visit(preview) { _, element ->
            textRuns(element.optJSONObject("paragraph")?.optJSONArray("elements"), preview)
            element.optJSONObject("table")?.optJSONArray("tableRows").visit(preview) { _, row ->
                row.optJSONArray("tableCells").visit(preview) { _, cell ->
                    paragraphs(cell.optJSONArray("content"), preview, depth + 1)
                }
            }
        }
    }

    private fun textRuns(elements: JSONArray?, preview: Preview) {
        elements.visit(preview) { _, element ->
            (element.optJSONObject("textRun")?.opt("content") as? String)?.let(preview::add)
        }
    }

    private fun cells(values: JSONArray?, preview: Preview) {
        if (values == null) return
        var remainingCells = GoogleEditorPolicy.MAX_CELLS
        if (values.length() > MAX_ROWS) preview.truncated = true
        for (i in 0 until minOf(values.length(), MAX_ROWS)) {
            if (preview.isFull) { preview.truncated = true; break }
            val row = values.optJSONArray(i) ?: continue
            val count = minOf(row.length(), remainingCells)
            if (row.length() > count) preview.truncated = true
            if (count < 1) break
            for (j in 0 until count) {
                if (j > 0) preview.add("\t")
                val value = row.opt(j)
                if (value is String || value is Number || value is Boolean) preview.add(value.toString())
            }
            remainingCells -= count
            preview.add("\n")
        }
    }

    private inline fun JSONArray?.visit(preview: Preview, limit: Int = MAX_ELEMENTS, block: (Int, JSONObject) -> Unit) {
        if (this == null) return
        if (length() > limit) preview.truncated = true
        for (i in 0 until minOf(length(), limit)) {
            if (preview.isFull || !preview.consume()) {
                preview.truncated = true
                break
            }
            optJSONObject(i)?.let { block(i, it) }
        }
    }

    private class Preview {
        private val output = StringBuilder()
        private var elements = MAX_ELEMENTS
        var truncated = false
        val isFull get() = output.length >= MAX_CHARS
        fun consume() = elements-- > 0

        fun add(value: String) {
            val capacity = MAX_CHARS - output.length
            if (value.length > capacity) truncated = true
            output.append(value.take(capacity).map {
                if ((it.isISOControl() && it !in "\r\n\t") || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it
            }.joinToString(""))
        }

        fun result(): String = output.toString().trim().ifBlank { "No supported text returned." } +
            if (truncated) "\n[Preview truncated.]" else ""
    }
}
