package com.omnidev.workspace.data.admin

import org.json.JSONObject

/**
 * Which rung each unattended run used, so a run that died leaves that evidence behind instead of
 * an unexplained failure. Small on purpose: one line per run, capped, no message content.
 */
internal class RunCapabilityStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {

    companion object {
        const val MAX_RUNS = 16
        private val TOKEN = Regex("[A-Za-z0-9:_-]{1,128}")
    }

    data class Record(
        val rung: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val awakeHold: String = "",
    )

    fun recordStart(token: String, lease: CapabilityLease): Record? {
        if (!token.matches(TOKEN)) return null
        val record = Record(lease.label, nowMs(), 0L)
        write(readMap() + (token to record))
        return record
    }

    fun recordEnd(token: String): Record? {
        if (!token.matches(TOKEN)) return null
        val existing = readMap()[token] ?: return null
        val updated = existing.copy(endedAtMs = nowMs())
        write(readMap() + (token to updated))
        return updated
    }

    /** What happened to the awake hold for this run: held, or the reason it could not be. */
    fun recordAwake(token: String, hold: String): Record? {
        if (!token.matches(TOKEN)) return null
        val existing = readMap()[token] ?: return null
        val updated = existing.copy(awakeHold = hold.take(48))
        write(readMap() + (token to updated))
        return updated
    }

    fun read(token: String): Record? = readMap()[token]

    private fun readMap(): Map<String, Record> {
        val raw = readSnapshot()?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            root.keys().asSequence().mapNotNull { key ->
                val value = root.optJSONObject(key) ?: return@mapNotNull null
                key to Record(
                    rung = value.optString("rung", ""),
                    startedAtMs = value.optLong("startedAtMs", 0L),
                    endedAtMs = value.optLong("endedAtMs", 0L),
                    awakeHold = value.optString("awakeHold", "")
                )
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun write(entries: Map<String, Record>) {
        val root = JSONObject()
        entries.entries
            .sortedByDescending { it.value.startedAtMs }
            .take(MAX_RUNS)
            .forEach { (token, record) ->
                root.put(token, JSONObject().apply {
                    put("rung", record.rung)
                    put("startedAtMs", record.startedAtMs)
                    put("endedAtMs", record.endedAtMs)
                    put("awakeHold", record.awakeHold)
                })
            }
        runCatching { writeSnapshot(root.toString()) }
    }
}
