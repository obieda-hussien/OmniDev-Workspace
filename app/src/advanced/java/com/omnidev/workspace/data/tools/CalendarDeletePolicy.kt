package com.omnidev.workspace.data.tools

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.json.JSONArray
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Deletion requires affirmative API evidence for a narrow subset of primary-calendar events. */
internal object CalendarDeletePolicy {
    const val ACTION = "delete_private_event"
    const val LIST = "list_private_delete_targets"
    private val fields = "id,etag,summary,visibility,status,eventType,organizer(email,self)," +
        "start(date,dateTime),end(date,dateTime),attendees(self),attendeesOmitted,recurrence,recurringEventId," +
        "originalStartTime,conferenceData,hangoutLink,privateCopy"
    private val base = "https://www.googleapis.com/calendar/v3/calendars/primary/events".toHttpUrl()
    private val allowed = setOf("action", "account", "event_id")
    private val idPattern = Regex("[0-9a-v]{5,256}")
    private val etagPattern = Regex("\"[A-Za-z0-9_+/=-]{1,128}\"")
    private val unsafeText = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")
    private val dayPattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    data class Target(val account: String, val id: String)
    class Snapshot(val target: Target, val title: String, val whenText: String, val etag: String)
    enum class Result { DELETED, STALE, UNKNOWN }

    fun parse(args: Map<String, String>): Target? {
        if (args.keys != allowed || args["action"] != ACTION) return null
        val account = CalendarReadPolicy.address(args["account"]) ?: return null
        val id = args["event_id"]?.takeIf(idPattern::matches) ?: return null
        return Target(account, id)
    }

    fun url(target: Target, deleting: Boolean): HttpUrl {
        require(idPattern.matches(target.id))
        return base.newBuilder().addPathSegment(target.id)
            .apply {
                if (deleting) addQueryParameter("sendUpdates", "none") else addQueryParameter("fields", fields)
            }.build()
    }

    fun listingUrl(now: Long): HttpUrl =
        CalendarReadPolicy.eventsUrl(now).toHttpUrl().newBuilder()
            .setQueryParameter("fields", "nextPageToken,items($fields)").build()

    fun targets(account: String, response: JSONObject): String {
        val rows = JSONArray()
        val items = response.optJSONArray("items")
        for (index in 0 until minOf(items?.length() ?: 0, 10)) {
            val item = items?.optJSONObject(index) ?: continue
            val id = item.optString("id").takeIf(idPattern::matches) ?: continue
            val eligible = inspect(Target(account, id), item) ?: continue
            // The provider title is only available in the explicit confirmation, not this list.
            rows.put(JSONObject().put("id", id).put("time", eligible.whenText))
        }
        val more = if (response.optString("nextPageToken").isNotBlank()) " More events exist; this list is bounded." else ""
        return "Eligible private primary-calendar targets (up to 10 upcoming). No changes made.$more\n$rows"
    }

    fun inspect(target: Target, resource: JSONObject): Snapshot? {
        fun absentOrEmptyArray(name: String): Boolean =
            !resource.has(name) || resource.optJSONArray(name)?.length() == 0
        fun falseOrAbsent(name: String): Boolean = !resource.has(name) || resource.opt(name) == false

        if (resource.optString("id") != target.id || resource.optString("visibility") != "private" ||
            resource.optString("status") != "confirmed" || resource.optString("eventType") != "default" ||
            !absentOrEmptyArray("attendees") || !falseOrAbsent("attendeesOmitted") ||
            !absentOrEmptyArray("recurrence") || resource.has("recurringEventId") || resource.has("originalStartTime") ||
            resource.has("conferenceData") || resource.has("hangoutLink") || !falseOrAbsent("privateCopy")
        ) return null

        val organizer = resource.optJSONObject("organizer") ?: return null
        if (organizer.opt("self") != true || CalendarReadPolicy.address(organizer.optString("email")) != target.account) {
            return null
        }
        val title = resource.opt("summary") as? String ?: return null
        if (title.isBlank() || title.length > 120 || title != title.trim() || unsafeText.containsMatchIn(title)) return null
        val etag = resource.opt("etag") as? String ?: return null
        if (!etagPattern.matches(etag)) return null
        val start = resource.optJSONObject("start") ?: return null
        val end = resource.optJSONObject("end") ?: return null
        val whenText = describeTime(start, end) ?: return null
        return Snapshot(target, title, whenText, etag)
    }

    fun preview(snapshot: Snapshot): String =
        "Delete one private event from the primary Google Calendar. No guests or invitations.\n" +
            "Account: ${snapshot.target.account}\nEvent ID: ${snapshot.target.id}\n" +
            "Title: ${snapshot.title}\n${snapshot.whenText}"

    fun response(status: Int): Result = when (status) {
        204 -> Result.DELETED
        412 -> Result.STALE
        else -> Result.UNKNOWN
    }

    private fun describeTime(start: JSONObject, end: JSONObject): String? {
        if (start.has("date") || end.has("date")) {
            if (start.has("dateTime") || end.has("dateTime")) return null
            val from = start.opt("date") as? String ?: return null
            val until = end.opt("date") as? String ?: return null
            if (!validDay(from) || !validDay(until) || until <= from) return null
            return "All-day start: $from\nAll-day end (exclusive): $until"
        }
        val from = start.opt("dateTime") as? String ?: return null
        val until = end.opt("dateTime") as? String ?: return null
        val fromMillis = CalendarCreatePolicy.instant(from) ?: return null
        val untilMillis = CalendarCreatePolicy.instant(until) ?: return null
        if (untilMillis <= fromMillis) return null
        return "Start: $from\nEnd: $until"
    }

    private fun validDay(date: String): Boolean {
        if (!dayPattern.matches(date)) return false
        val position = ParsePosition(0)
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return format.parse(date, position) != null && position.index == date.length
    }
}
