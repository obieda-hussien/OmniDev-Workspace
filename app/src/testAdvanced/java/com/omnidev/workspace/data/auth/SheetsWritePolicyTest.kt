package com.omnidev.workspace.data.auth

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SheetsWritePolicyTest {
    private val id = "Book_12"
    private val tab = "Raw data"
    private val metadata = JSONObject("""{"spreadsheetId":"Book_12","properties":{"title":"Sample"},"sheets":[{"properties":{"sheetId":7,"title":"Raw data","sheetType":"GRID","gridProperties":{"rowCount":100,"columnCount":30}}}]}""")

    @Test fun exactRangeAndRectangularPrimitiveMatrixOnly() {
        assertNotNull(SheetsWritePolicy.parse("A1:B2", """[[1,true],["=SUM(A9)",12.5]]"""))
        assertNull(SheetsWritePolicy.parse("A:B", "[[1,2]]"))
        assertNull(SheetsWritePolicy.parse("A1:B50", "[[1,2]]"))
        assertNull(SheetsWritePolicy.parse("A1:B2", "[[1,2]]"))
        assertNull(SheetsWritePolicy.parse("A1:A2", "[[1],[null]]"))
        assertNull(SheetsWritePolicy.parse("A1", "[[\"\" ]]"))
        assertNull(SheetsWritePolicy.parse("A1", "[[9007199254740993]]"))
        assertNull(SheetsWritePolicy.parse("A1", "[[1.00000000000000001]]"))
        assertNull(SheetsWritePolicy.parse("A1", "[['invalid JSON']]"))
        assertNull(SheetsWritePolicy.parse("A1", "[[1]] trailing"))
        assertNull(SheetsWritePolicy.parse("A1", "[".repeat(1000) + "1" + "]".repeat(1000)))
        assertNotNull(SheetsWritePolicy.parse("A1", """[["[quoted]"]]"""))
    }

    @Test fun selectionPinsStableSheetIdAndValidatesGridBounds() {
        val change = requireNotNull(SheetsWritePolicy.parse("A1:B2", "[[1,2],[3,4]]"))
        val target = SheetsWritePolicy.select(id, tab, change, metadata)
        assertEquals(7, target?.sheetId)
        assertNull(SheetsWritePolicy.select("other", tab, change, metadata))
        assertNull(SheetsWritePolicy.select(id, "Other", change, metadata))
        assertNull(SheetsWritePolicy.select(id, tab, requireNotNull(SheetsWritePolicy.parse("A101", "[[1]]")), metadata))
    }

    @Test fun confirmsExactRawDispatchAndRejectsMismatchedEvidence() = runBlocking {
        val change = requireNotNull(SheetsWritePolicy.parse("A1:B1", """[["=1+1",true]]"""))
        val target = requireNotNull(SheetsWritePolicy.select(id, tab, change, metadata))
        var requests = 0
        assertEquals(SheetsWritePolicy.Outcome.NOT_APPROVED,
            SheetsWritePolicy.submit(target, { false }) { requests++; JSONObject() })
        assertEquals(0, requests)
        assertEquals(SheetsWritePolicy.Outcome.CONFIRMED,
            SheetsWritePolicy.submit(target, { it.contains(tab) && it.contains(id) && it.contains("=1+1") }) { body ->
                requests++
                assertEquals("RAW", body.optString("valueInputOption"))
                val one = body.getJSONArray("data").getJSONObject(0)
                val filter = one.getJSONObject("dataFilter")
                assertEquals(7, filter.getJSONObject("gridRange").getInt("sheetId"))
                assertEquals(0, filter.getJSONObject("gridRange").getInt("startRowIndex"))
                val output = JSONObject().put("spreadsheetId", id).put("totalUpdatedSheets", 1)
                    .put("responses", org.json.JSONArray().put(JSONObject().put("dataFilter", filter)
                        .put("updatedRows", 1).put("updatedColumns", 2).put("updatedCells", 2)
                        .put("updatedData", JSONObject().put("values", one.getJSONArray("values")))))
                assertFalse(SheetsWritePolicy.confirms(target, JSONObject(output.toString()).put("spreadsheetId", "wrong")))
                output
            })
        assertEquals(1, requests)
        assertEquals(SheetsWritePolicy.Outcome.UNVERIFIED,
            SheetsWritePolicy.submit(target, { true }) { requests++; throw java.io.IOException() })
        assertEquals(2, requests)
    }

    @Test fun blankCreationConfirmsTitleIdAndInitialTabAndNeverRepeats() = runBlocking {
        var requests = 0
        val denied = SheetsWritePolicy.create("New book", { false }) { requests++; JSONObject() }
        assertEquals(SheetsWritePolicy.Outcome.NOT_APPROVED, denied.outcome)
        assertEquals(0, requests)
        val created = SheetsWritePolicy.create("New book", { it.endsWith("New book") }) { request ->
            requests++
            assertEquals(setOf("properties"), request.keys().asSequence().toSet())
            assertEquals("New book", request.getJSONObject("properties").getString("title"))
            JSONObject("""{"spreadsheetId":"Book_12","properties":{"title":"New book"},"sheets":[{"properties":{"title":"Sheet1"}}]}""")
        }
        assertEquals(SheetsWritePolicy.Creation(SheetsWritePolicy.Outcome.CONFIRMED, id, "Sheet1"), created)
        val ambiguous = SheetsWritePolicy.create("New book", { true }) {
            requests++
            JSONObject("""{"spreadsheetId":"Book_12","properties":{"title":"Wrong"}}""")
        }
        assertEquals(SheetsWritePolicy.Outcome.UNVERIFIED, ambiguous.outcome)
        assertEquals(2, requests)
    }
}
