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
)

internal data class NotificationWakeState(
    val rule: NotificationWatchRule? = null,
    val pending: List<NotificationWakeEvent> = emptyList(),
)

internal fun conversationKey(pkg: String, shortcut: String): String =
    MessageDigest.getInstance("SHA-256").digest("$pkg\u0000$shortcut".toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/** The watermark and pending wakes share one atomic write. Callers serialize access. */
internal class NotificationWakeStore(
    private val readSnapshot: () -> ByteArray?,
    private val writeSnapshot: (ByteArray) -> Unit,
) {
    companion object {
        const val MAX_PENDING_WAKES = 32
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
            )
        }
        return NotificationWakeState(rule, pending)
    }

    fun save(state: NotificationWakeState) {
        val rule = state.rule
        val json = JSONObject().put("active", rule != null)
        if (rule != null) {
            json.put("package", rule.packageName).put("key", rule.conversationKey)
                .put("startedAt", rule.startedAtMs).put("watermark", rule.lastMatchedAtMs)
                .put("matches", rule.matchedCount)
        }
        val events = JSONArray()
        state.pending.forEach { event ->
            events.put(JSONObject().put("package", event.packageName)
                .put("digest", event.conversationDigest).put("timestamp", event.timestampMs))
        }
        json.put("pending", events)
        writeSnapshot(json.toString().toByteArray(Charsets.UTF_8))
    }

    fun recordMatch(
        state: NotificationWakeState,
        event: NotificationWakeEvent,
        nowMs: Long,
    ): NotificationWakeState? {
        val rule = state.rule ?: return null
        val next = NotificationWatchPolicy.match(
            rule, event.packageName, event.conversationDigest, event.timestampMs, nowMs,
        ) ?: return null
        // A watch on a busy conversation would otherwise grow this list forever: every match
        // copies the whole backlog and rewrites it. Keep the newest wakes and drop the oldest.
        val pending = (state.pending + event).takeLast(MAX_PENDING_WAKES)
        return NotificationWakeState(next, pending).also { save(it) }
    }
}
