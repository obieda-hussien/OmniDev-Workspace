package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.auth.GoogleEditorService
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoogleEditorPreviewTest {
    @Test fun extractsDocsParagraphAndTableTextWithoutDumpingOtherMetadata() {
        val document = JSONObject("""{
          "title":"Weekly report", "namedRanges":{"privateNode":"Not in preview"},
          "body":{"content":[{"paragraph":{"elements":[{"textRun":{"content":"First sentence"}}]}},
            {"table":{"tableRows":[{"tableCells":[{"content":[{"paragraph":{"elements":[
              {"textRun":{"content":"Table entry","textStyle":{"link":{"url":"https://example.com"}}}}
            ]}}]}]}]}}]}
        }""")
        val preview = GoogleEditorPreview.render(GoogleEditorService.DOCS, document)
        assertTrue(preview.contains("First sentence"))
        assertTrue(preview.contains("Table entry"))
        assertFalse(preview.contains("example.com"))
        assertFalse(preview.contains("Not in preview"))
    }

    @Test fun limitsSlidesAndExtractsOnlyText() {
        val shape = JSONObject("""{"shape":{"text":{"textElements":[{"textRun":{"content":"Visible text"}}]}}}""")
        val pages = JSONArray()
        repeat(20) {
            pages.put(JSONObject().put("pageElements", JSONArray().put(shape)))
        }
        val preview = GoogleEditorPreview.render(GoogleEditorService.SLIDES, JSONObject().put("slides", pages))
        assertTrue(preview.contains("Visible text"))
        assertFalse(preview.contains("Slide 16:"))
        assertTrue(preview.endsWith("[Preview truncated.]"))
    }

    @Test fun neverExceedsTextOrCellBounds() {
        val huge = JSONObject().put("values", JSONArray().put(JSONArray().put("x".repeat(12_000))))
        assertTrue(GoogleEditorPreview.render(GoogleEditorService.SHEETS, huge).length <= 10_024)
        val row = JSONArray()
        repeat(201) { row.put("cell $it") }
        val preview = GoogleEditorPreview.render(GoogleEditorService.SHEETS, JSONObject().put("values", JSONArray().put(row)))
        assertTrue(preview.contains("cell 199"))
        assertFalse(preview.contains("cell 200"))
        assertTrue(preview.endsWith("[Preview truncated.]"))
    }
}
