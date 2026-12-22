package com.omnidev.workspace.data.autopilot

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.AtomicFile
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.omnidev.workspace.R
import com.omnidev.workspace.data.background.BackgroundChatRun
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class AutopilotControlState(
    val enabled: Boolean = false,
    val armedTaskPrompt: String? = null,
    val armedBy: String? = null,
    val armedAtMs: Long = 0,
    val lastRunToken: String? = null,
    val lastRunState: String? = null,
    val lastRunAtMs: Long = 0,
    val instruction: String? = null,
    /** How late a notification may arrive and still be judged. A dozing phone delivers late by default. */
    val eventWindowMinutes: Int = DEFAULT_EVENT_WINDOW_MINUTES,
    /** Wakes that failed since the last one that finished, so a broken watch cannot fail forever. */
    val consecutiveFailures: Int = 0,
    /** What the newest failure said, shown once when the watch is stopped. */
    val lastFailure: String? = null,
    /**
     * The task text the owner was already told about, once, because nothing in it matched a step a
     * wake may take. Kept so a watch that runs every hour does not repeat the same notice, and
     * cleared on every arm so a re-armed task is judged again.
     */
    val unreadableNoticeFor: String? = null,
) {
    companion object {
        const val DEFAULT_EVENT_WINDOW_MINUTES = 15
        const val MIN_EVENT_WINDOW_MINUTES = 1
        const val MAX_EVENT_WINDOW_MINUTES = 120

        fun clampWindowMinutes(minutes: Int): Int =
            minutes.coerceIn(MIN_EVENT_WINDOW_MINUTES, MAX_EVENT_WINDOW_MINUTES)
    }
}

internal fun shouldDisarmOnRunEnd(state: AutopilotControlState, runState: String): Boolean =
    state.armedBy == "agent" && runState == BackgroundChatRun.STATE_COMPLETED

internal object AutopilotControl {
    private const val FILE_NAME = "omni-autopilot-control-v1.json"
    private const val CHANNEL_ID = "omni_autopilot_control"
    private const val ARMED_NOTIFICATION_ID = 0x4f42
    private const val UNREADABLE_NOTIFICATION_ID = 0x4f43
    private var instance: AutopilotControlStore? = null

    suspend fun state(context: Context): StateFlow<AutopilotControlState> =
        withContext(Dispatchers.IO) { store(context).state }

    suspend fun setEnabled(context: Context, enabled: Boolean) = withContext(Dispatchers.IO) {
        store(context).setEnabled(enabled)
    }

    /** The task prompt is shown to the owner. Keep conversation content out of it. */
    suspend fun arm(context: Context, taskPrompt: String, by: String, instruction: String?) =
        withContext(Dispatchers.IO) {
            store(context).arm(taskPrompt, by, instruction)
            if (by == "agent") {
                notifyOwner(context, ARMED_NOTIFICATION_ID, "The agent armed the autopilot", taskPrompt)
            }
        }

    /** The caller's reason is transient and can contain private context. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun disarm(context: Context, reason: String) = withContext(Dispatchers.IO) {
        store(context).disarm()
    }

    suspend fun recordRun(context: Context, token: String, state: String, atMs: Long) =
        withContext(Dispatchers.IO) {
            store(context).recordRun(token, state, atMs)
        }

    suspend fun setEventWindow(context: Context, minutes: Int) = withContext(Dispatchers.IO) {
        store(context).setEventWindow(minutes)
    }

    suspend fun recordRunState(context: Context, token: String, state: String) =
        withContext(Dispatchers.IO) { store(context).recordRunState(token, state) }

    /** Counts a failed wake and clears the count on a finished one. Returns the new failure count. */
    suspend fun recordOutcome(context: Context, state: String, failure: String?): Int =
        withContext(Dispatchers.IO) {
            store(context).recordOutcome(state, failure)
            store(context).state.value.consecutiveFailures
        }

    @Synchronized
    private fun store(context: Context): AutopilotControlStore {
        check(!context.isDeviceProtectedStorage) { "Autopilot needs credential-protected storage" }
        return instance ?: run {
            val file = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
            AutopilotControlStore(
                readRecord = { file.readFully().toString(Charsets.UTF_8) },
                writeRecord = { persist(file, it) },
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
        // AtomicFile can report a failed rename without throwing.
        if (!file.readFully().contentEquals(expected)) throw IOException("Autopilot control state not committed")
    }

    /**
     * Tells the owner, once, that his task's wording maps to no step a wake may take.
     *
     * The scope rule makes an unreadable task do nothing, and doing nothing in silence reads as a
     * broken feature rather than a working safety rule. So he is told what it could not read and
     * what it therefore did not do, in his own words, with the words it does understand.
     */
    suspend fun notifyUnreadableTask(context: Context, taskPrompt: String) = withContext(Dispatchers.IO) {
        val alreadyTold = store(context).state.value.unreadableNoticeFor == taskPrompt
        if (!alreadyTold) {
            store(context).recordUnreadableNotice(taskPrompt)
            notifyOwner(
                context = context,
                id = UNREADABLE_NOTIFICATION_ID,
                title = "The agent could not read your standing task",
                text = "\"" + taskPrompt.trim().take(180) + "\" - nothing in these words matches " +
                    "a step it may take, so it left everything alone. Re-arm it with words like " +
                    "delete, edit, run, send or pay.",
            )
        }
    }

    @Suppress("MissingPermission")
    private fun notifyOwner(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Autopilot control", NotificationManager.IMPORTANCE_LOW)
                )
            }
            manager.notify(
                id,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                    .setAutoCancel(true)
                    .build()
            )
        } catch (_: SecurityException) {
            // The saved control state remains authoritative if permission changes.
        }
    }
}

internal class AutopilotControlStore(
    readRecord: () -> String,
    private val writeRecord: (String) -> Unit,
) {
    private val mutable = MutableStateFlow(
        try {
            decode(JSONObject(readRecord()))
        } catch (_: FileNotFoundException) {
            AutopilotControlState()
        }
    )
    val state: StateFlow<AutopilotControlState> = mutable.asStateFlow()

    fun setEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }

    fun arm(taskPrompt: String, by: String, instruction: String?) {
        require(taskPrompt.isNotBlank()) { "An autopilot task prompt is required" }
        require(by == "user" || by == "agent") { "Autopilot must be armed by the user or agent" }
        update {
            it.copy(
                armedTaskPrompt = taskPrompt,
                armedBy = by,
                armedAtMs = System.currentTimeMillis(),
                instruction = instruction,
                unreadableNoticeFor = null,
            )
        }
    }

    fun disarm() = update {
        it.copy(armedTaskPrompt = null, armedBy = null, armedAtMs = 0, instruction = null)
    }

    fun setEventWindow(minutes: Int) = update {
        it.copy(eventWindowMinutes = AutopilotControlState.clampWindowMinutes(minutes))
    }

    fun recordOutcome(runState: String, failure: String?) = update {
        when (runState) {
            BackgroundChatRun.STATE_COMPLETED -> it.copy(consecutiveFailures = 0, lastFailure = null)
            BackgroundChatRun.STATE_FAILED -> it.copy(
                consecutiveFailures = if (it.consecutiveFailures == Int.MAX_VALUE) {
                    Int.MAX_VALUE
                } else {
                    it.consecutiveFailures + 1
                },
                lastFailure = failure?.filterNot(Char::isISOControl)?.trim()?.take(200)
                    ?.takeIf { text -> text.isNotEmpty() } ?: it.lastFailure,
            )
            else -> it
        }
    }

    fun recordRun(token: String, state: String, atMs: Long) = update {
        it.copy(lastRunToken = token, lastRunState = state, lastRunAtMs = atMs)
    }

    /** Marks that the owner has been told this task text maps to no step, so it is said once. */
    fun recordUnreadableNotice(taskPrompt: String) = update { it.copy(unreadableNoticeFor = taskPrompt) }

    fun recordRunState(token: String, state: String) = update {
        if (it.lastRunToken == token) it.copy(lastRunState = state) else it
    }

    @Synchronized
    private fun update(transform: (AutopilotControlState) -> AutopilotControlState) {
        val next = transform(mutable.value)
        writeRecord(
            JSONObject()
                .put("enabled", next.enabled)
                .put("armedTaskPrompt", next.armedTaskPrompt ?: JSONObject.NULL)
                .put("armedBy", next.armedBy ?: JSONObject.NULL)
                .put("armedAtMs", next.armedAtMs)
                .put("lastRunToken", next.lastRunToken ?: JSONObject.NULL)
                .put("lastRunState", next.lastRunState ?: JSONObject.NULL)
                .put("lastRunAtMs", next.lastRunAtMs)
                .put("instruction", next.instruction ?: JSONObject.NULL)
                .put("eventWindowMinutes", next.eventWindowMinutes)
                .put("consecutiveFailures", next.consecutiveFailures)
                .put("lastFailure", next.lastFailure ?: JSONObject.NULL)
                .put("unreadableNoticeFor", next.unreadableNoticeFor ?: JSONObject.NULL)
                .toString()
        )
        mutable.value = next
    }

    private fun decode(json: JSONObject) = AutopilotControlState(
        enabled = json.getBoolean("enabled"),
        armedTaskPrompt = json.nullableString("armedTaskPrompt"),
        armedBy = json.nullableString("armedBy"),
        armedAtMs = json.getLong("armedAtMs"),
        lastRunToken = json.nullableString("lastRunToken"),
        lastRunState = json.nullableString("lastRunState"),
        lastRunAtMs = json.getLong("lastRunAtMs"),
        instruction = json.nullableString("instruction"),
        // Older records have no window; the generous default applies and is written on next change.
        eventWindowMinutes = AutopilotControlState.clampWindowMinutes(
            if (json.has("eventWindowMinutes")) json.getInt("eventWindowMinutes")
            else AutopilotControlState.DEFAULT_EVENT_WINDOW_MINUTES
        ),
        consecutiveFailures = if (json.has("consecutiveFailures")) {
            json.getInt("consecutiveFailures").coerceAtLeast(0)
        } else {
            0
        },
        lastFailure = json.nullableString("lastFailure"),
        unreadableNoticeFor = json.nullableString("unreadableNoticeFor"),
    )

    private fun JSONObject.nullableString(key: String): String? =
        if (isNull(key)) null else getString(key)
}
