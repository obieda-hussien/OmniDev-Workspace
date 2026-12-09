package com.omnidev.workspace.data.autopilot

import android.content.ComponentName
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.test.platform.app.InstrumentationRegistry
import com.omnidev.workspace.data.tools.AgentNotificationService
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/** Invoked in two phases by run-notification-wake.sh. */
class NotificationWakeAfterKillTest {
    @Test
    fun notificationWakeAfterKill() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val arguments = InstrumentationRegistry.getArguments()
        val phase = arguments.getString("phase")
        assumeNotNull(phase)
        val marker = context.getFileStreamPath("wake-kill-ready")
        val record = File(context.noBackupFilesDir, "omni-notification-autopilot-v1.json")

        when (phase) {
            "seed" -> {
                val conversation = requireNotNull(arguments.getString("conversation"))
                require(conversation.matches(Regex("[a-z0-9-]+")))
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest("com.whatsapp\u0000$conversation".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                assertTrue("This build must include the notification listener", NotificationAutopilot.supported(context))
                NotificationListenerService.requestRebind(ComponentName(context, AgentNotificationService::class.java))
                withTimeout(20_000) { NotificationAutopilot.state.first { it.connected } }
                NotificationAutopilot.setDiscovery(true)

                // The production arm path accepts only a current candidate observed by the listener.
                val launch = instrumentation.uiAutomation.executeShellCommand(
                    "am start -W -n com.whatsapp/.PostConversation --es conversation $conversation --es text seed"
                )
                val result = ParcelFileDescriptor.AutoCloseInputStream(launch).bufferedReader().use { it.readText() }
                assertTrue(result, result.contains("Status: ok"))
                val candidate = withTimeout(20_000) {
                    NotificationAutopilot.state.first { status ->
                        status.candidates.any { it.conversationKey == digest && it.label == "Instinct" }
                    }.candidates.single { it.conversationKey == digest }
                }
                NotificationAutopilot.start(context, candidate)
                withTimeout(10_000) {
                    NotificationAutopilot.state.first { it.rule?.conversationKey == digest }
                }
                marker.writeText(digest)
            }
            "verify" -> {
                val digest = marker.readText()
                val processStartedAt = System.currentTimeMillis() -
                    (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
                assertTrue("Verifier process predated the seed marker", processStartedAt > marker.lastModified())

                val beforeVerify = context.getFileStreamPath("wake-kill-observed")
                assertTrue("No wake store snapshot collected before verify instrumentation", beforeVerify.isFile)
                val bytes = record.readBytes()
                assertTrue("Wake store changed after the pre-verify snapshot", bytes.contentEquals(beforeVerify.readBytes()))
                val state = NotificationWakeStore({ bytes }, { error("Read-only verification") }).read()
                val rule = requireNotNull(state.rule) { "The saved watch is missing" }
                assertEquals(digest, rule.conversationKey)
                // Experiment 1 shares this watch, so a wake it produced must not satisfy this
                // assertion: only an event newer than the snapshot taken before the second post counts.
                val since = arguments.getString("since")?.toLongOrNull() ?: 0L
                assertTrue("No pending wake for the watched conversation after arming", state.pending.any {
                    it.packageName == "com.whatsapp" && it.conversationDigest == digest &&
                        it.timestampMs > maxOf(rule.startedAtMs, since)
                })
            }
            else -> error("Unknown phase: $phase")
        }
    }
}
