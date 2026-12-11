package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.engine.BuildLoopEvidence
import org.json.JSONObject

/**
 * Attempts already spent on a build repair, kept as one small JSON snapshot so a run that is
 * interrupted resumes at the attempt it reached instead of starting over.
 *
 * Only the attempt count, a digest of the last error and the final result are kept: enough to skip
 * completed attempts, nothing that belongs in a log.
 */
internal class BuildLoopEvidenceStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : BuildLoopEvidence {

    companion object {
        const val MAX_TOKENS = 8
        private const val MAX_DIGEST = 160
        private val TOKEN = Regex("[A-Za-z0-9:_-]{1,128}")
    }

    private data class Entry(
        val attempts: Int,
        val lastErrors: String,
        val result: String,
        val atMs: Long,
    )

    override fun completedAttempts(token: String): Int = read()[token]?.attempts ?: 0

    override fun recordAttempt(token: String, attempt: Int, errors: String) {
        if (!token.matches(TOKEN)) return
        val entries = read().toMutableMap()
        val previous = entries[token]
        entries[token] = Entry(
            attempts = maxOf(attempt, previous?.attempts ?: 0),
            lastErrors = digest(errors),
            result = previous?.result.orEmpty(),
            atMs = nowMs()
        )
        write(entries)
    }

    override fun result(token: String): String? = read()[token]?.result?.takeIf { it.isNotBlank() }

    override fun recordResult(token: String, result: String) {
        if (!token.matches(TOKEN)) return
        val entries = read().toMutableMap()
        val previous = entries[token] ?: Entry(0, "", "", nowMs())
        entries[token] = previous.copy(result = result.take(MAX_DIGEST), atMs = nowMs())
        write(entries)
    }

    private fun digest(errors: String): String =
        errors.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
            .take(MAX_DIGEST)

    private fun read(): Map<String, Entry> {
        val raw = readSnapshot()?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            root.keys().asSequence().mapNotNull { key ->
                val value = root.optJSONObject(key) ?: return@mapNotNull null
                key to Entry(
                    attempts = value.optInt("attempts", 0),
                    lastErrors = value.optString("lastErrors", ""),
                    result = value.optString("result", ""),
                    atMs = value.optLong("atMs", 0L)
                )
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun write(entries: Map<String, Entry>) {
        val trimmed = entries.entries
            .sortedByDescending { it.value.atMs }
            .take(MAX_TOKENS)
        val root = JSONObject()
        trimmed.forEach { (token, entry) ->
            root.put(token, JSONObject().apply {
                put("attempts", entry.attempts)
                put("lastErrors", entry.lastErrors)
                put("result", entry.result)
                put("atMs", entry.atMs)
            })
        }
        runCatching { writeSnapshot(root.toString()) }
    }
}
