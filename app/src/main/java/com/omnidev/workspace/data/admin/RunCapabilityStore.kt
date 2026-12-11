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
        val repair: String = "",
        val repairOutcome: String = "",
        val changedFiles: String = "",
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

    /** Which trigger fired and which directory the repair ran in, or the reason it was skipped. */
    fun recordRepair(token: String, trigger: String, directory: String): Record? {
        if (!token.matches(TOKEN)) return null
        val existing = readMap()[token] ?: return null
        val label = (trigger.take(60) + " @ " + directory.take(120)).take(200)
        val updated = existing.copy(repair = label)
        write(readMap() + (token to updated))
        return updated
    }

    /** How the repair ended, and the paths it left changed for the user to decide on. */
    fun recordRepairOutcome(token: String, outcome: String, changedFiles: String): Record? {
        if (!token.matches(TOKEN)) return null
        val existing = readMap()[token] ?: return null
        val updated = existing.copy(
            repairOutcome = outcome.take(200),
            changedFiles = changedFiles.take(600),
            endedAtMs = if (existing.endedAtMs == 0L) nowMs() else existing.endedAtMs,
        )
        write(readMap() + (token to updated))
        return updated
    }

    /** True while a repair has no recorded outcome and is younger than [maxAgeMs]. */
    fun repairRunning(token: String, nowMs: Long, maxAgeMs: Long): Boolean {
        val record = read(token) ?: return false
        return record.repairOutcome.isBlank() && nowMs - record.startedAtMs < maxAgeMs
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
                    awakeHold = value.optString("awakeHold", ""),
                    repair = value.optString("repair", ""),
                    repairOutcome = value.optString("repairOutcome", ""),
                    changedFiles = value.optString("changedFiles", "")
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
                    put("repair", record.repair)
                    put("repairOutcome", record.repairOutcome)
                    put("changedFiles", record.changedFiles)
                })
            }
        runCatching { writeSnapshot(root.toString()) }
    }
}
