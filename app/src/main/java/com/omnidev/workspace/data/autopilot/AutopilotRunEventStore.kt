package com.omnidev.workspace.data.autopilot

import org.json.JSONObject

internal data class AutopilotRunEvent(
    val packageName: String,
    val conversationDigest: String,
    val createdAtMs: Long,
    /** Who the notification showed as the sender, sanitized. Never message text. */
    val senderLabel: String? = null,
    /** The conversation that woke the run, sanitized; lets a per-contact grant match a reply. */
    val conversationLabel: String? = null,
    /** Old run records cannot authorize a reply without an arming stamp. */
    val armedAtMs: Long = 0,
)

internal class AutopilotRunEventStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val MAX_EVENTS = 16
        private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
        private const val MAX_TOKEN_LENGTH = 128
        private val DIGEST = Regex("[0-9a-f]{64}")
    }

    @Synchronized
    fun put(token: String, event: AutopilotRunEvent) {
        if (!token.isValidToken() || !event.isValid()) return
        val events = read().toMutableMap()
        events[token] = event
        write(pruneEvents(events, nowMs()))
    }

    @Synchronized
    fun take(token: String): AutopilotRunEvent? {
        if (!token.isValidToken()) return null
        val events = read().toMutableMap()
        val event = events.remove(token) ?: return null
        write(events)
        return event
    }

    @Synchronized
    fun prune() {
        val events = read()
        val pruned = pruneEvents(events, nowMs())
        if (pruned.size != events.size) write(pruned)
    }

    private fun read(): Map<String, AutopilotRunEvent> {
        val raw = readSnapshot() ?: return emptyMap()
        return try {
            val root = JSONObject(raw)
            val events = if (root.has("events")) root.getJSONObject("events") else return emptyMap()
            val out = linkedMapOf<String, AutopilotRunEvent>()
            for (token in events.keys()) {
                if (!token.isValidToken()) continue
                val obj = events.optJSONObject(token) ?: continue
                val event = obj.toEvent() ?: continue
                out[token] = event
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun write(events: Map<String, AutopilotRunEvent>) {
        val out = JSONObject()
        val entries = JSONObject()
        events.forEach { (token, event) ->
            entries.put(
                token,
                JSONObject()
                    .put("package", event.packageName)
                    .put("digest", event.conversationDigest)
                    .put("createdAt", event.createdAtMs)
                    .put("armedAt", event.armedAtMs)
                    .apply {
                        event.senderLabel?.let { put("sender", it) }
                        event.conversationLabel?.let { put("conversation", it) }
                    },
            )
        }
        out.put("events", entries)
        writeSnapshot(out.toString())
    }

    private fun pruneEvents(
        events: Map<String, AutopilotRunEvent>,
        now: Long,
    ): Map<String, AutopilotRunEvent> {
        val fresh = events.filterValues { now - it.createdAtMs <= MAX_AGE_MS }
        if (fresh.size <= MAX_EVENTS) return fresh
        return fresh.entries
            .sortedBy { it.value.createdAtMs }
            .takeLast(MAX_EVENTS)
            .associate { it.key to it.value }
    }

    private fun JSONObject.toEvent(): AutopilotRunEvent? {
        return try {
            val event = AutopilotRunEvent(
                packageName = getString("package"),
                conversationDigest = getString("digest"),
                createdAtMs = getLong("createdAt"),
                armedAtMs = optLong("armedAt"),
                senderLabel = optString("sender").takeIf { it.isNotEmpty() },
                conversationLabel = optString("conversation").takeIf { it.isNotEmpty() },
            )
            if (event.isValid()) event else null
        } catch (_: Exception) {
            null
        }
    }

    private fun AutopilotRunEvent.isValid(): Boolean =
        packageName.isNotBlank() && conversationDigest.matches(DIGEST) && createdAtMs > 0

    private fun String.isValidToken(): Boolean = isNotBlank() && length <= MAX_TOKEN_LENGTH
}
