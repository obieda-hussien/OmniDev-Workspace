package com.omnidev.workspace.data.tools

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarReadPolicyTest {
    @Test fun onlyExplicitAccountAndReadActionAreAccepted() {
        assertEquals("owner@example.com", CalendarReadPolicy.account(
            mapOf("action" to "list_upcoming", "account" to " OWNER@example.com ")
        ))
        assertNull(CalendarReadPolicy.account(mapOf("action" to "list_upcoming")))
        for (extra in listOf("calendar_id", "url", "query", "page_token", "invitee")) {
            assertNull(CalendarReadPolicy.account(mapOf(
                "action" to "list_upcoming", "account" to "owner@example.com", extra to "unexpected"
            )))
        }
        assertNull(CalendarReadPolicy.account(mapOf("action" to "insert", "account" to "owner@example.com")))
    }

    @Test fun requestIsBoundedToOwnedPrimaryCalendarAndMinimalFields() {
        val url = CalendarReadPolicy.eventsUrl(1_700_000_000_000).toHttpUrl()
        assertEquals("www.googleapis.com", url.host)
        assertEquals("/calendar/v3/calendars/primary/events", url.encodedPath)
        assertEquals("2023-11-14T22:13:20Z", url.queryParameter("timeMin"))
        assertEquals("2023-11-21T22:13:20Z", url.queryParameter("timeMax"))
        assertEquals("10", url.queryParameter("maxResults"))
        assertEquals("true", url.queryParameter("singleEvents"))
        assertEquals("startTime", url.queryParameter("orderBy"))
        assertEquals("nextPageToken,items(summary,visibility,start(date,dateTime),end(date,dateTime))",
            url.queryParameter("fields"))
    }

    @Test fun outputOmitsPrivateTitlesAndUnrequestedMetadata() {
        fun event(title: String, visibility: String) = JSONObject()
            .put("summary", title)
            .put("visibility", visibility)
            .put("description", "omit description")
            .put("location", "omit location")
            .put("attendees", JSONArray().put("omit attendees"))
            .put("start", JSONObject().put("date", "2026-12-04"))
            .put("end", JSONObject().put("date", "2026-12-05"))
        val response = JSONObject().put("nextPageToken", "hidden-pagination-token").put("items", JSONArray()
            .put(event("Public workshop", "public"))
            .put(event("private appointment", "private"))
            .put(event("confidential agenda", "confidential")))
        val result = CalendarReadPolicy.render(response)
        assertTrue(result.contains("Public workshop"))
        assertTrue(result.contains("Busy"))
        assertTrue(result.contains("more events"))
        assertTrue(result.contains("2026-12-04"))
        for (omitted in listOf("private appointment", "confidential agenda", "omit description",
            "omit location", "omit attendees", "hidden-pagination-token")) assertFalse(result.contains(omitted))
    }
    @Test fun outputDoesNotExceedTenItemsEvenIfServerReturnsMore() {
        val events = JSONArray()
        for (i in 1..12) {
            events.put(JSONObject().put("summary", "CalendarFixture-$i")
                .put("start", JSONObject().put("dateTime", "2026-12-04T10:30:00+02:00"))
                .put("end", JSONObject().put("dateTime", "2026-12-04T11:30:00+02:00")))
        }
        val result = CalendarReadPolicy.render(JSONObject().put("items", events))
        assertTrue(result.contains("CalendarFixture-10"))
        assertFalse(result.contains("CalendarFixture-11"))
        assertFalse(result.contains("CalendarFixture-12"))
    }
}
