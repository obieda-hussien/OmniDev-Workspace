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
    /** How it ended: the run's own first line, with the reply verdict in front when one was refused. */
    val detail: String,
    /**
     * What the run noted while it was going: what it spent, and what the scope gate refused. Kept apart
     * from [detail] so that finishing the run cannot wipe it - the money line is the only place the
     * owner learns what a wake charged, and it has to survive the ending.
     */
    val notes: String = "",
)

/**
 * The recent wakes, so the owner can see what the autopilot has been doing and stop it.
 *
 * A wake used to leave nothing he could look at: the panel showed only "Last run: <state> on
 * <time>". This keeps a short bounded list with what woke each run, what it noted while it ran, and how
 * it ended.
 *
 * This is not a privacy boundary and does not pretend to be one. On a wake the run's own first line is
 * the text the reply carried, so what is stored can be the opening of a message that went to a contact.
 */
internal class AutopilotRunHistoryStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
) {
    companion object {
        const val MAX_ENTRIES = 12
        const val RUNNING = "RUNNING"
        /**
         * How it ended gets the smaller budget: the run's own line is the most replaceable thing on the
         * entry, and the panel shows the run itself separately.
         */
        private const val MAX_DETAIL_CHARS = 120
        /** What the run noted gets its own budget, so the money line is never what the ending cuts. */
        const val MAX_NOTES_CHARS = 180
        /** What an entry may already hold from before the budgets were split. Reading never shortens it. */
        private const val MAX_READ_CHARS = 180
        private const val MONEY_NOTE = "Spent:"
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
                            // Read with the older, larger bound: an entry written before the budgets
                            // were split must not lose text on the first read after an upgrade.
                            detail = item.optString("detail").take(MAX_READ_CHARS),
                            notes = item.optString("notes").take(MAX_NOTES_CHARS),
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
        val next = listOf(entry.copy(outcome = RUNNING, detail = "", notes = "")) +
            read().filterNot { it.token == entry.token }
        write(next.take(MAX_ENTRIES))
    }

    /**
     * Appends to what a wake noted while it ran. Notes live apart from the ending so that finishing the
     * run keeps them; the money line and the scope-gate line are written here.
     */
    fun note(token: String, note: String) {
        val current = read()
        if (current.none { it.token == token }) return
        write(
            current.map {
                if (it.token != token) {
                    it
                } else {
                    val line = note.lineSequence().firstOrNull()?.trim().orEmpty()
                    it.copy(notes = fittedNotes(
                        listOf(it.notes, line).filter { part -> part.isNotEmpty() }.joinToString(" • "),
                        MAX_NOTES_CHARS,
                    ))
                }
            }
        )
    }

    /**
     * Records how a wake ended, keeping what it noted. A token that is no longer in the list is ignored.
     */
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
                        detail = fitted(detail?.lineSequence()?.firstOrNull()?.trim().orEmpty(), MAX_DETAIL_CHARS),
                    )
                }
            }
        )
    }

    /**
     * The notes, cut to the budget with every charge kept ahead of the rest. A note that states a charge
     * is kept first; what is left of the budget goes to the newest notes, because a run that spends twice
     * must not lose the second charge to the first note it wrote.
     */
    private fun fittedNotes(notes: String, cap: Int): String {
        if (notes.length <= cap) return notes
        val segments = notes.split(" • ")
        val keep = BooleanArray(segments.size)
        var used = 0
        fun take(index: Int) {
            keep[index] = true
            used += segments[index].length + 3
        }
        for (index in segments.indices) {
            if (MONEY_NOTE in segments[index] && used + segments[index].length + 3 <= cap) take(index)
        }
        for (index in segments.indices.reversed()) {
            if (!keep[index] && used + segments[index].length + 3 <= cap) take(index)
        }
        return fitted(segments.filterIndexed { index, _ -> keep[index] }.joinToString(" • "), cap)
    }

    /**
     * Cut to the cap at a note or word boundary. A line that ends mid-word reads like a bug, and a half
     * money line is worse than a missing one, so a note is kept whole or dropped.
     */
    private fun fitted(text: String, cap: Int): String {
        if (text.length <= cap) return text
        val head = text.take(cap)
        val segment = head.lastIndexOf(" • ")
        if (segment > 0) return head.take(segment)
        val space = head.lastIndexOf(' ')
        return if (space > 0) head.take(space) else head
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
                    .put("notes", entry.notes)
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
