package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.CalendarAccess
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CalendarCreatePolicyTest {
    private val now = 1796256000000L // 2026-12-03T00:00:00Z
    private val valid = mapOf(
        "action" to "create_private_event", "account" to "test@example.org", "summary" to "Team focus",
        "start" to "2026-12-04T19:30:00+02:00", "end" to "2026-12-04T20:30:00+02:00"
    )
    private val eventId = "7c684c121bc04222953df9133e7b8a23"

    @Test fun eventHasOnlyPrivateFieldsAndAnExplicitOffset() {
        val event = requireNotNull(CalendarCreatePolicy.parse(valid, now))
        val payload = CalendarCreatePolicy.payload(event, eventId)
        assertEquals(setOf("id", "summary", "start", "end", "visibility"), payload.keys().asSequence().toSet())
        assertEquals("private", payload.getString("visibility"))
        assertTrue(CalendarCreatePolicy.preview(event).contains("2026-12-04T19:30:00+02:00"))
        assertTrue(CalendarCreatePolicy.preview(event).contains("2026-12-04T17:30:00Z"))
        assertTrue(CalendarCreatePolicy.preview(event).contains("test@example.org"))
        assertTrue(CalendarCreatePolicy.URL.startsWith("https://www.googleapis.com/calendar/v3/calendars/primary/events?"))
        assertTrue(CalendarCreatePolicy.URL.contains("sendUpdates=none"))
    }

    @Test fun rejectsExtraFieldsSummarySpoofingAndInvalidBounds() {
        assertNull(CalendarCreatePolicy.parse(valid + ("attendees" to "other@example.org"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("calendarId" to "someone_else"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("summary" to "title\nInvite: yes"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("summary" to "a\u202Etxt"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("start" to "2026-12-04T19:30:00"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("start" to "2026-02-29T19:30:00+02:00"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("start" to "2026-12-04T19:30:00+14:01"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("start" to "2026-12-04T21:30:00+02:00"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("start" to "2026-12-01T19:30:00Z"), now))
        assertNull(CalendarCreatePolicy.parse(valid + ("end" to "2026-12-06T20:30:00+02:00"), now))
        assertNull(CalendarCreatePolicy.parse(valid + mapOf(
            "start" to "2028-01-01T00:00:00Z", "end" to "2028-01-01T01:00:00Z"
        ), now))
    }

    @Test fun receiptRequiresExactIdTimesSummaryVisibilityAndNoAttendees() {
        val event = requireNotNull(CalendarCreatePolicy.parse(valid, now))
        val receipt = CalendarCreatePolicy.payload(event, eventId).put("status", "confirmed")
        receipt.getJSONObject("start").put("dateTime", "2026-12-04T17:30:00Z")
        receipt.getJSONObject("end").put("dateTime", "2026-12-04T18:30:00Z")
        assertTrue(CalendarCreatePolicy.confirmed(event, eventId, receipt))
        assertFalse(CalendarCreatePolicy.confirmed(event, "unexpected", receipt))
        assertFalse(CalendarCreatePolicy.confirmed(event, eventId, JSONObject(receipt.toString()).put("visibility", "public")))
        assertFalse(CalendarCreatePolicy.confirmed(event, eventId, JSONObject(receipt.toString()).put("status", "cancelled")))
        assertFalse(CalendarCreatePolicy.confirmed(event, eventId, JSONObject(receipt.toString()).put("attendees", org.json.JSONArray().put(JSONObject()))))
    }

    @Test fun missingOrDeclinedApprovalNeverDispatches() = runBlocking {
        val event = requireNotNull(CalendarCreatePolicy.parse(valid, now))
        val denied = CalendarTool.approveCreate(event, ConfirmationGate { kind, preview, _ ->
            assertEquals(ConfirmationKind.CONNECTED_APP_ACTION, kind)
            assertEquals(CalendarCreatePolicy.preview(event), preview)
            false
        }, { "v1" }, { error("Declined request reached Google") })
        assertTrue(denied.isError)
        assertFalse(denied.retryable)
        assertEquals("USER_ACTION_REQUIRED", denied.classification)
        val missing = CalendarTool.approveCreate(event, null, { "v1" }, { error("Missing gate reached Google") })
        assertTrue(missing.isError)
    }

    @Test fun approvedUnverifiedDispatchDoesNotRetryAndReportsRequestedId() = runBlocking {
        val event = requireNotNull(CalendarCreatePolicy.parse(valid, now))
        var submissions = 0
        val result = CalendarTool.approveCreate(event, ConfirmationGate { _, _, _ -> true }, { "v1" }) { version ->
            assertEquals("v1", version)
            submissions++
            throw CalendarAccess.UnverifiedCreate(eventId)
        }
        assertEquals(1, submissions)
        assertTrue(result.isError)
        assertFalse(result.retryable)
        assertEquals("REMOTE_WRITE_UNVERIFIED", result.classification)
        assertTrue(result.output.contains(eventId))
    }
}
