package com.omnidev.workspace.data.autopilot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.omnidev.workspace.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs the build repair loop for one unattended run, outside any chat turn.
 *
 * A tool call is capped at sixty seconds, so the loop cannot be a tool: it is the run's own work,
 * started here as durable work that survives the process. The fix is left in the working tree, the
 * changed files are recorded and reported, and nothing is committed, pushed or merged.
 */
class BuildRepairWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val DEFAULT_COMMAND = "./gradlew assembleDebug"
        private const val KEY_TOKEN = "token"
        private const val KEY_DIRECTORY = "directory"
        private const val KEY_COMMAND = "command"
        private const val CHANNEL = "omni_build_repair"
        private const val NOTIFICATION_ID = 0x8E11

        /** Queues one repair run. Returns false when the work could not be scheduled at all. */
        fun enqueue(
            context: Context,
            token: String,
            directory: String,
            command: String = DEFAULT_COMMAND,
        ): Boolean = runCatching {
            val request = OneTimeWorkRequestBuilder<BuildRepairWorker>()
                .setInputData(
                    workDataOf(
                        KEY_TOKEN to token,
                        KEY_DIRECTORY to directory,
                        KEY_COMMAND to command,
                    )
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("omni_build_repair-$token", ExistingWorkPolicy.KEEP, request)
            true
        }.getOrDefault(false)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val token = inputData.getString(KEY_TOKEN) ?: return@withContext Result.success()
        val directory = inputData.getString(KEY_DIRECTORY) ?: return@withContext Result.success()
        val command = inputData.getString(KEY_COMMAND) ?: DEFAULT_COMMAND
        val app = applicationContext
        val store = AutopilotWakeRun.capabilityStore(app)
        val session = HeadlessBuildRepairSession(app)

        val outcome = try {
            session.repair.run(token, directory, command) { progress -> notify(app, "Repairing the build", progress) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            BuildRepairOutcome.Stopped(1, failure.message ?: "the repair run could not start")
        }

        val changed = runCatching { session.changedFiles(directory) }.getOrDefault("")
        store.recordRepairOutcome(token, outcome.summary(), changed)
        // The autopilot lifecycle speaks the chat-run states, so the outcome is mapped onto them.
        runCatching {
            AutopilotControl.recordRunState(
                app,
                token,
                if (outcome is BuildRepairOutcome.Succeeded) {
                    com.omnidev.workspace.data.background.BackgroundChatRun.STATE_COMPLETED
                } else {
                    com.omnidev.workspace.data.background.BackgroundChatRun.STATE_FAILED
                },
            )
        }
        notify(
            app,
            if (outcome is BuildRepairOutcome.Succeeded) "Build repaired" else "Build repair failed",
            if (changed.isBlank()) outcome.summary() else outcome.summary() + "\n\n" + changed,
        )
        if (outcome is BuildRepairOutcome.Succeeded) Result.success() else Result.failure()
    }

    private fun notify(context: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        try {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Build repair", NotificationManager.IMPORTANCE_LOW)
            )
            manager.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(title)
                    .setContentText(text.lineSequence().first().take(140))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(2_500)))
                    .setOnlyAlertOnce(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .build()
            )
        } catch (_: SecurityException) {
            // The recorded run result remains authoritative if notification permission changed.
        }
    }
}
