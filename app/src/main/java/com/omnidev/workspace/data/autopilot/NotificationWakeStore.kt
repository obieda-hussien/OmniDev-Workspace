package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.autopilot.NotificationWatchPolicy
import com.omnidev.workspace.domain.autopilot.NotificationWatchRule
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class NotificationWakeEvent(
    val packageName: String,
    val conversationDigest: String,
    val timestampMs: Long,
    /** How far beyond on-time delivery this event arrived; 0 means on time. */
    val lateByMs: Long = 0,
    val owedRun: Boolean = false,
    val handledByRun: String? = null,
    val handledAtMs: Long? = null,
    /** Who the notification showed as the sender, sanitized. Never message text. */
    val senderLabel: String? = null,
    /** The conversation the notification belonged to, sanitized. For a direct chat this is the sender. */
    val conversationLabel: String? = null,
)

internal data class NotificationWakeState(
    val rule: NotificationWatchRule? = null,
    val pending: List<NotificationWakeEvent> = emptyList(),
    val activeRunToken: String? = null,
)

internal fun conversationKey(pkg: String, shortcut: String): String =
    MessageDigest.getInstance("SHA-256").digest("$pkg\u0000$shortcut".toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/** A resumed queue either started a follow-up run or holds a live run that must be re-examined. */
internal data class WakeResume(val startedToken: String?, val recheckInMs: Long?)

/** The watermark and pending wakes share one atomic write. Callers serialize access. */
internal class NotificationWakeStore(
    private val readSnapshot: () -> ByteArray?,
    private val writeSnapshot: (ByteArray) -> Unit,
) {
    companion object {
        const val MAX_PENDING_WAKES = 32
        // Handled events are the record that a message was answered. Keeping every one would grow
        // the file without bound on a long-lived watch, so only recent runs are kept, and the
        // newest run's record always stays whole.
        const val MAX_HANDLED_WAKES = 64
    }

    fun read(): NotificationWakeState {
        val bytes = readSnapshot() ?: return NotificationWakeState()
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        val rule = if (!json.getBoolean("active")) null else NotificationWatchRule(
            json.getString("package"),
            json.getString("key").also { require(it.matches(Regex("[0-9a-f]{64}"))) },
            json.getLong("startedAt").also { require(it > 0) },
            json.getLong("watermark").also { require(it >= 0) },
            json.getInt("matches").also { require(it >= 0) },
        )
        val events = if (json.has("pending")) json.getJSONArray("pending") else JSONArray()
        val pending = List(events.length()) { index ->
            val event = events.getJSONObject(index)
            NotificationWakeEvent(
                event.getString("package"),
                event.getString("digest"),
                event.getLong("timestamp"),
                lateByMs = if (event.has("late")) event.getLong("late") else 0,
                owedRun = event.optBoolean("owedRun"),
                handledByRun = if (event.has("handledByRun")) event.getString("handledByRun") else null,
                handledAtMs = if (event.has("handledAt")) event.getLong("handledAt") else null,
                senderLabel = event.optString("sender").takeIf { it.isNotEmpty() },
                conversationLabel = event.optString("conversation").takeIf { it.isNotEmpty() },
            )
        }
        return NotificationWakeState(rule, pending,
            if (json.has("activeRun")) json.getString("activeRun") else null)
    }

    fun save(state: NotificationWakeState) {
        val rule = state.rule
        val json = JSONObject().put("active", rule != null)
        if (rule != null) {
            json.put("package", rule.packageName).put("key", rule.conversationKey)
                .put("startedAt", rule.startedAtMs).put("watermark", rule.lastMatchedAtMs)
                .put("matches", rule.matchedCount)
        }
        state.activeRunToken?.let { json.put("activeRun", it) }
        val events = JSONArray()
        state.pending.forEach { event ->
            events.put(JSONObject().put("package", event.packageName)
                .put("digest", event.conversationDigest).put("timestamp", event.timestampMs)
                .apply {
                    if (event.lateByMs > 0) put("late", event.lateByMs)
                    if (event.owedRun) put("owedRun", true)
                    event.handledByRun?.let { put("handledByRun", it) }
                    event.handledAtMs?.let { put("handledAt", it) }
                    event.senderLabel?.let { put("sender", it) }
                    event.conversationLabel?.let { put("conversation", it) }
                })
        }
        json.put("pending", events)
        writeSnapshot(json.toString().toByteArray(Charsets.UTF_8))
    }

    fun recordMatch(
        state: NotificationWakeState,
        event: NotificationWakeEvent,
        nowMs: Long,
        maxEventAgeMs: Long = NotificationWatchPolicy.DEFAULT_MAX_EVENT_AGE_MS,
    ): NotificationWakeState? {
        val rule = state.rule ?: return null
        val next = NotificationWatchPolicy.match(
            rule, event.packageName, event.conversationDigest, event.timestampMs, nowMs, maxEventAgeMs,
        ) ?: return null
        return state.copy(rule = next, pending = retainWakes(state.pending + event)).also(::save)
    }

    fun receive(
        event: NotificationWakeEvent,
        nowMs: Long,
        mayStart: Boolean,
        maxEventAgeMs: Long = NotificationWatchPolicy.DEFAULT_MAX_EVENT_AGE_MS,
    ): NotificationWakeState? {
        val state = read()
        return recordMatch(
            state,
            event.copy(owedRun = mayStart || state.activeRunToken != null),
            nowMs,
            maxEventAgeMs,
        )
    }

    /** Callers serialize arrivals, dispatch and terminal callbacks across suspension points. */
    suspend fun startPending(
        state: NotificationWakeState,
        nowMs: Long,
        start: suspend (List<NotificationWakeEvent>) -> String?,
    ): String? {
        if (state.activeRunToken != null) return null
        val batch = state.pending.filter { it.owedRun }
        if (batch.isEmpty()) return null
        val token = start(batch) ?: return null
        val recorded = state.pending.map {
            if (it.owedRun) it.copy(owedRun = false, handledByRun = token, handledAtMs = nowMs) else it
        }
        save(state.copy(activeRunToken = token, pending = retainWakes(recorded)))
        return token
    }

    /**
     * A live run is left alone but reports when it must be examined again: a run that dies with
     * no terminal callback would otherwise hold the queue forever when no further wake arrives.
     */
    suspend fun resumePending(
        nowMs: Long,
        recoverIfLive: suspend (String) -> Long?,
        start: suspend (List<NotificationWakeEvent>) -> String?,
    ): WakeResume {
        val state = read()
        val token = state.activeRunToken ?: return WakeResume(startPending(state, nowMs, start), null)
        val recheckInMs = recoverIfLive(token)
        if (recheckInMs != null) return WakeResume(null, recheckInMs)
        return WakeResume(finishRun(token, nowMs, start), null)
    }

    suspend fun finishRun(
        token: String,
        nowMs: Long,
        start: suspend (List<NotificationWakeEvent>) -> String?,
    ): String? {
        val state = read()
        if (state.activeRunToken != token) return null
        return clearAndDrain(state, nowMs, start)
    }

    private suspend fun clearAndDrain(
        state: NotificationWakeState,
        nowMs: Long,
        start: suspend (List<NotificationWakeEvent>) -> String?,
    ): String? {
        val idle = state.copy(activeRunToken = null, pending = retainWakes(state.pending))
        save(idle)
        return startPending(idle, nowMs, start)
    }

    /** Owed events are never dropped; the waiting backlog and the older handled history are bounded. */
    private fun retainWakes(events: List<NotificationWakeEvent>): List<NotificationWakeEvent> {
        val owed = events.filter { it.owedRun }
        val waiting = events.filter { !it.owedRun && it.handledByRun == null }.takeLast(MAX_PENDING_WAKES)
        val handled = events.filter { !it.owedRun && it.handledByRun != null }
        val newestRun = handled.lastOrNull()?.handledByRun
        val currentRun = handled.filter { it.handledByRun == newestRun }
        val olderRuns = handled.filter { it.handledByRun != newestRun }.takeLast(MAX_HANDLED_WAKES)
        return (owed + waiting + olderRuns + currentRun).sortedBy { it.timestampMs }
    }
}
