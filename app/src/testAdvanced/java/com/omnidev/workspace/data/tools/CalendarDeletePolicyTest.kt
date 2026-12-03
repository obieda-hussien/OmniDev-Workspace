package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CalendarDeletePolicyTest {
    private val account = "owner@example.org"
    private val eventId = "7c684c121bc04222953df9133e7b8a23"
    private val args = mapOf("action" to "delete_private_event", "account" to account, "event_id" to eventId)
    private val etag = "\"82463189\""

    private fun resource() = JSONObject()
        .put("id", eventId).put("etag", etag).put("summary", "Private appointment")
        .put("organizer", JSONObject().put("email", account).put("self", true))
        .put("start", JSONObject().put("dateTime", "2026-12-04T19:30:00+02:00"))
        .put("end", JSONObject().put("dateTime", "2026-12-04T20:30:00+02:00"))
        .put("status", "confirmed").put("eventType", "default").put("visibility", "private")

    @Test fun deletionTargetListSuppressesPrivateTitlesAndRejectsUnsafeEvents() {
        val eligible = resource()
        val shared = resource().put("id", "111111").put("attendees", org.json.JSONArray().put(JSONObject()))
        val result = CalendarDeletePolicy.targets(account,
            JSONObject().put("items", org.json.JSONArray().put(eligible).put(shared)))
        assertTrue(result.contains(eventId))
        assertFalse(result.contains("111111"))
        assertFalse(result.contains(eligible.optString("summary")))
    }

    @Test fun requestAndPreviewBindSingleOwnedEventVersion() {
        val target = requireNotNull(CalendarDeletePolicy.parse(args))
        val snapshot = requireNotNull(CalendarDeletePolicy.inspect(target, resource()))
        assertEquals(etag, snapshot.etag)
        val preview = CalendarDeletePolicy.preview(snapshot)
        for (expected in listOf(account, eventId, "Private appointment", "2026-12-04T19:30:00+02:00")) {
            assertTrue(preview.contains(expected))
        }
        val url = CalendarDeletePolicy.url(target, deleting = true)
        assertEquals("/calendar/v3/calendars/primary/events/$eventId", url.encodedPath)
        assertEquals(setOf("sendUpdates"), url.queryParameterNames)
        assertEquals("none", url.queryParameter("sendUpdates"))
        assertNull(CalendarDeletePolicy.parse(args + ("calendar" to "other")))
        assertNull(CalendarDeletePolicy.parse(args + ("event_id" to "../other")))
    }

    @Test fun staleUnsafeOrAmbiguousResourceCannotBeApproved() {
        val target = requireNotNull(CalendarDeletePolicy.parse(args))
        val unsafe = listOf(resource().put("eventType", "birthday"), resource().put("visibility", "default"),
            resource().put("status", "cancelled"), resource().put("etag", "*"), resource().put("etag", "W/$etag"),
            resource().put("attendees", JSONArray().put(JSONObject())), resource().put("attendeesOmitted", true),
            resource().put("recurringEventId", "parent"), resource().put("recurrence", JSONArray().put("RRULE")),
            resource().put("originalStartTime", JSONObject()), resource().put("conferenceData", JSONObject()),
            resource().put("summary", "Title\u202E"),
            resource().put("organizer", JSONObject().put("email", account).put("self", false)),
            resource().put("organizer", JSONObject().put("email", "other@example.org").put("self", true)))
        unsafe.forEach { assertNull(CalendarDeletePolicy.inspect(target, it)) }
        assertNull(CalendarDeletePolicy.inspect(target, resource().apply { remove("etag") }))
    }

    @Test fun dateOnlyRequiredToBeValidAndEndIsExclusive() {
        val target = requireNotNull(CalendarDeletePolicy.parse(args))
        val allDay = resource().put("start", JSONObject().put("date", "2026-12-04"))
            .put("end", JSONObject().put("date", "2026-12-05"))
        assertTrue(CalendarDeletePolicy.preview(requireNotNull(CalendarDeletePolicy.inspect(target, allDay))).contains("exclusive"))
        assertNull(CalendarDeletePolicy.inspect(target, allDay.put("end", JSONObject().put("date", "2026-02-29"))))
    }

    @Test fun noGateOrRejectionNeverDispatches() = runBlocking {
        val target = requireNotNull(CalendarDeletePolicy.parse(args))
        val snapshot = requireNotNull(CalendarDeletePolicy.inspect(target, resource()))
        val result = CalendarTool.approveDelete(ConfirmationGate { kind, preview, _ ->
            assertEquals(ConfirmationKind.CONNECTED_APP_ACTION, kind)
            assertEquals(CalendarDeletePolicy.preview(snapshot), preview)
            false
        }, { snapshot }, { error("Unexpected delete") })
        assertTrue(result.isError)
        assertFalse(result.retryable)
        val noGate = CalendarTool.approveDelete(null, { error("Unexpected metadata access") }, { error("Unexpected delete") })
        assertTrue(noGate.isError)
    }

    @Test fun explicitOutcomesDoNotTriggerAnyResubmission() = runBlocking {
        val target = requireNotNull(CalendarDeletePolicy.parse(args))
        val snapshot = requireNotNull(CalendarDeletePolicy.inspect(target, resource()))
        val gate = ConfirmationGate { _, _, _ -> true }
        var dispatches = 0
        for (result in CalendarDeletePolicy.Result.entries) {
            val reply = CalendarTool.approveDelete(gate, { snapshot }) {
                assertSame(snapshot, it)
                dispatches++
                result
            }
            assertEquals(result != CalendarDeletePolicy.Result.DELETED, reply.isError)
            assertFalse(reply.retryable)
        }
        assertEquals(CalendarDeletePolicy.Result.entries.size, dispatches)
        assertEquals(CalendarDeletePolicy.Result.STALE, CalendarDeletePolicy.response(412))
        assertEquals(CalendarDeletePolicy.Result.UNKNOWN, CalendarDeletePolicy.response(404))
        assertEquals(CalendarDeletePolicy.Result.UNKNOWN, CalendarDeletePolicy.response(200))
        assertEquals(CalendarDeletePolicy.Result.DELETED, CalendarDeletePolicy.response(204))
    }
}
