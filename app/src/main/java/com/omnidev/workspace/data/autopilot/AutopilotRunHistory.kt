package com.omnidev.workspace.data.autopilot

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** One wake, as the owner will read it in settings. */
internal data class WakeHistoryEntry(
    val token: String,
    val startedAtMs: Long,
    val packageName: String,
    val conversationLabel: String?,
    val lateByMs: Long,
    val outcome: String,
    /** What it did or what failed, first line only. */
    val detail: String,
)

/**
 * The recent wakes, so the owner can see what the autopilot has been doing and stop it.
 *
 * A wake used to leave nothing he could look at: the panel showed only "Last run: <state> on
 * <time>". This keeps a short bounded list with what woke each run, what it did, and how it ended.
 * Only identifiers and the run's own first line are stored; no message text.
 */
internal class AutopilotRunHistoryStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
) {
    companion object {
        const val MAX_ENTRIES = 12
        const val RUNNING = "RUNNING"
        private const val MAX_DETAIL_CHARS = 180
        private val TOKEN = Regex("[A-Za-z0-9:_-]{1,128}")
    }

    fun read(): List<WakeHistoryEntry> {
        val raw = readSnapshot() ?: return emptyList()
        return try {
            val root = JSONObject(raw)
            val list = if (root.has("wakes")) root.getJSONArray("wakes") else return emptyList()
            buildList {
                for (index in 0 until list.length()) {
                    val item = list.optJSONObject(index) ?: continue
                    val token = item.optString("token")
                    if (!token.matches(TOKEN)) continue
                    add(
                        WakeHistoryEntry(
                            token = token,
                            startedAtMs = item.optLong("startedAt"),
                            packageName = item.optString("package"),
                            conversationLabel = item.optString("conversation").takeIf { it.isNotEmpty() },
                            lateByMs = item.optLong("late"),
                            outcome = item.optString("outcome").ifEmpty { RUNNING },
                            detail = item.optString("detail").take(MAX_DETAIL_CHARS),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Records a wake the moment it starts, so a run that dies still leaves a trace. */
    fun start(entry: WakeHistoryEntry) {
        if (!entry.token.matches(TOKEN)) return
        val next = listOf(entry.copy(outcome = RUNNING, detail = "")) +
            read().filterNot { it.token == entry.token }
        write(next.take(MAX_ENTRIES))
    }

    /** Appends to the detail of a wake that is still running. */
    fun note(token: String, note: String) {
        val current = read()
        if (current.none { it.token == token }) return
        write(
            current.map {
                if (it.token != token) {
                    it
                } else {
                    val line = note.lineSequence().firstOrNull()?.trim()?.take(MAX_DETAIL_CHARS).orEmpty()
                    it.copy(detail = listOf(it.detail, line).filter { part -> part.isNotEmpty() }
                        .joinToString(" • ").take(MAX_DETAIL_CHARS))
                }
            }
        )
    }

    /** Records how a wake ended. A token that is no longer in the list is ignored. */
    fun finish(token: String, outcome: String, detail: String?) {
        val current = read()
        if (current.none { it.token == token }) return
        write(
            current.map {
                if (it.token != token) {
                    it
                } else {
                    it.copy(
                        outcome = outcome,
                        detail = detail?.lineSequence()?.firstOrNull()?.trim()?.take(MAX_DETAIL_CHARS).orEmpty(),
                    )
                }
            }
        )
    }

    private fun write(entries: List<WakeHistoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("token", entry.token)
                    .put("startedAt", entry.startedAtMs)
                    .put("package", entry.packageName)
                    .put("late", entry.lateByMs)
                    .put("outcome", entry.outcome)
                    .put("detail", entry.detail)
                    .apply { entry.conversationLabel?.let { put("conversation", it) } }
            )
        }
        writeSnapshot(JSONObject().put("wakes", array).toString())
    }
}

/** The wake history on this device. */
internal object AutopilotRunHistory {
    private const val FILE_NAME = "omni-autopilot-wakes-v1.json"
    private var instance: AutopilotRunHistoryStore? = null

    fun start(context: Context, token: String, packageName: String, conversationLabel: String?, lateByMs: Long) {
        runCatching {
            store(context).start(
                WakeHistoryEntry(
                    token = token,
                    startedAtMs = System.currentTimeMillis(),
                    packageName = packageName,
                    conversationLabel = conversationLabel,
                    lateByMs = lateByMs,
                    outcome = AutopilotRunHistoryStore.RUNNING,
                    detail = "",
                )
            )
        }
    }

    /** Appends a line to what a running wake has done, keeping the outcome as it is. */
    fun note(context: Context, token: String, note: String) {
        runCatching { store(context).note(token, note) }
    }

    fun finish(context: Context, token: String, outcome: String, detail: String?) {
        runCatching { store(context).finish(token, outcome, detail) }
    }

    fun read(context: Context): List<WakeHistoryEntry> =
        runCatching { store(context).read() }.getOrDefault(emptyList())

    @Synchronized
    private fun store(context: Context): AutopilotRunHistoryStore {
        check(!context.isDeviceProtectedStorage) { "Autopilot needs credential-protected storage" }
        return instance ?: run {
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE_NAME))
            AutopilotRunHistoryStore(
                readSnapshot = {
                    try {
                        file.readFully().toString(Charsets.UTF_8)
                    } catch (_: FileNotFoundException) {
                        null
                    }
                },
                writeSnapshot = { persist(file, it) },
            ).also { instance = it }
        }
    }

    private fun persist(file: AtomicFile, record: String) {
        val expected = record.toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(expected)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        if (!file.readFully().contentEquals(expected)) throw IOException("Autopilot wake history not committed")
    }
}
