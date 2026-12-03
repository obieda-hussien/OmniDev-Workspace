package com.omnidev.workspace.data.tools

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/** Calendar mutation policy: one timed event, no recipients, on the owner's primary calendar. */
internal object CalendarCreatePolicy {
    const val ACTION = "create_private_event"
    const val URL = "https://www.googleapis.com/calendar/v3/calendars/primary/events" +
        "?sendUpdates=none&fields=id%2Cvisibility%2Cstatus%2Csummary%2Cstart(dateTime)%2Cend(dateTime)%2Cattendees"
    private const val DAY = 86_400_000L
    private val keys = setOf("action", "account", "summary", "start", "end")
    private val dateTime = Regex("([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})(Z|[+-][0-9]{2}:[0-9]{2})")
    private val unsafeText = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")
    private val idPattern = Regex("[a-f0-9]{32}")

    data class Event(
        val account: String,
        val title: String,
        val start: String,
        val end: String,
        val startMillis: Long,
        val endMillis: Long
    )

    fun parse(args: Map<String, String>, now: Long): Event? {
        if (args.keys != keys || args["action"] != ACTION) return null
        val account = CalendarReadPolicy.address(args["account"]) ?: return null
        val rawTitle = args["summary"] ?: return null
        if (rawTitle.length > 120 || unsafeText.containsMatchIn(rawTitle)) return null
        val title = rawTitle.trim().takeIf(String::isNotEmpty) ?: return null
        val start = args["start"] ?: return null
        val end = args["end"] ?: return null
        val startMillis = instant(start) ?: return null
        val endMillis = instant(end) ?: return null
        if (startMillis < now || endMillis > now + 366 * DAY || endMillis <= startMillis ||
            endMillis - startMillis > DAY
        ) return null
        return Event(account, title, start, end, startMillis, endMillis)
    }

    fun preview(event: Event): String = buildString {
        appendLine("Create one private event on the primary calendar. No guests or invitations.")
        appendLine("Account: ${event.account}")
        appendLine("Title: ${event.title}")
        appendLine("Start: ${event.start} (UTC ${utc(event.startMillis)})")
        append("End: ${event.end} (UTC ${utc(event.endMillis)})")
    }

    fun payload(event: Event, id: String): JSONObject {
        require(idPattern.matches(id))
        return JSONObject().put("id", id).put("summary", event.title).put("visibility", "private")
            .put("start", JSONObject().put("dateTime", event.start))
            .put("end", JSONObject().put("dateTime", event.end))
    }

    fun confirmed(event: Event, id: String, receipt: JSONObject): Boolean {
        val attendees = !receipt.has("attendees") || receipt.optJSONArray("attendees")?.length() == 0
        return idPattern.matches(id) && receipt.optString("id") == id && receipt.optString("status") == "confirmed" &&
            receipt.optString("visibility") == "private" && receipt.optString("summary") == event.title && attendees &&
            instant(receipt.optJSONObject("start")?.optString("dateTime").orEmpty()) == event.startMillis &&
            instant(receipt.optJSONObject("end")?.optString("dateTime").orEmpty()) == event.endMillis
    }

    private fun utc(value: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(value))

    private fun instant(value: String): Long? {
        val m = dateTime.matchEntire(value) ?: return null
        val (year, month, day, hour, minute, second, zone) = m.destructured
        val offset = if (zone == "Z") 0 else {
            val hours = zone.substring(1, 3).toInt()
            val minutes = zone.substring(4, 6).toInt()
            if (hours > 14 || minutes > 59 || (hours == 14 && minutes != 0) || zone == "-00:00") return null
            (hours * 60 + minutes) * if (zone.startsWith('-')) -1 else 1
        }
        if (year.toInt() !in 2000..9999) return null
        return try {
            GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
                isLenient = false
                clear()
                set(year.toInt(), month.toInt() - 1, day.toInt(), hour.toInt(), minute.toInt(), second.toInt())
            }.timeInMillis - offset * 60_000L
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
