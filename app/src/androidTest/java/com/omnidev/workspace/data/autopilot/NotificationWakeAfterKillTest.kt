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
import org.json.JSONObject
import kotlinx.coroutines.delay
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
                //
                // No `-W`: it makes `am start` wait for the activity to reach RESUMED, and on a slow
                // emulator that wait never returned - run 52099307256 sat in it for the script's whole
                // 300-second bound and the proof came back inconclusive instead of saying where it
                // stopped. The wait it was doing is already below, bounded, and it is the stronger
                // evidence: the candidate is read from the listener, not from a launch result.
                val launch = instrumentation.uiAutomation.executeShellCommand(
                    "am start -n com.whatsapp/.PostConversation --es conversation $conversation --es text seed"
                )
                val result = ParcelFileDescriptor.AutoCloseInputStream(launch).bufferedReader().use { it.readText() }
                assertTrue(
                    "The stand-in conversation did not start: $result",
                    !result.contains("Error") && !result.contains("Exception"),
                )
                val candidate = withTimeout(20_000) {
                    NotificationAutopilot.state.first { status ->
                        status.candidates.any { it.conversationKey == digest && it.label == "Instinct" }
                    }.candidates.single { it.conversationKey == digest }
                }
                NotificationAutopilot.start(context, candidate)
                withTimeout(10_000) {
                    NotificationAutopilot.state.first { it.rule?.conversationKey == digest }
                }
                // A wake only starts a run when the autopilot is on and a task is armed, so the
                // proof arms both before the experiments. No instruction is set: nothing may be
                // sent to the stand-in conversation from this test.
                AutopilotControl.setEnabled(context, true)
                AutopilotControl.arm(context, "Read the notification in the watched conversation", "user", null)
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
                // The wake must also have started a run: a stored event with no run behind it is
                // the boundary this proof exists to measure.
                val control = File(context.noBackupFilesDir, "omni-autopilot-control-v1.json")
                assertTrue("No autopilot control record was written", control.isFile)
                val controlJson = JSONObject(control.readText())
                val lastRunAt = controlJson.optLong("lastRunAtMs", 0L)
                assertTrue(
                    "No run was started from a wake: lastRunAtMs=$lastRunAt armedAt=${rule.startedAtMs}",
                    lastRunAt > rule.startedAtMs && !controlJson.isNull("lastRunToken"),
                )
            }
            "reply" -> {
                // The emulator has no model, so a real run cannot produce a reply. This phase
                // drives the sender directly against a live fixture to prove the send path.
                val conversation = requireNotNull(arguments.getString("conversation"))
                require(conversation.matches(Regex("[a-z0-9-]+")))
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest("com.whatsapp\u0000$conversation".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                NotificationListenerService.requestRebind(ComponentName(context, AgentNotificationService::class.java))
                withTimeout(20_000) { NotificationAutopilot.state.first { it.connected } }

                val launch = instrumentation.uiAutomation.executeShellCommand(
                    "am start -n com.whatsapp/.PostConversation --es conversation $conversation --es text reply-proof"
                )
                ParcelFileDescriptor.AutoCloseInputStream(launch).bufferedReader().use { it.readText() }

                var service: NotificationListenerService? = null
                val liveDeadline = System.currentTimeMillis() + 20_000
                while (System.currentTimeMillis() < liveDeadline) {
                    val candidate = NotificationAutopilot.listenerService()
                    val hasFixture = try {
                        candidate?.activeNotifications?.any { sbn ->
                            sbn.packageName == "com.whatsapp" && sbn.notification.shortcutId != null
                        } ?: false
                    } catch (_: Exception) {
                        false
                    }
                    if (candidate != null && hasFixture) {
                        service = candidate
                        break
                    }
                    delay(500)
                }
                assertTrue(
                    "No live com.whatsapp notification with a shortcutId appeared",
                    service != null,
                )

                val text = "reply-proof-" + digest.take(8)
                val proposed = WakeReplyEffect(WakeReplyRecipient("com.whatsapp", digest), text)
                val mismatch = AutopilotReplySender.send(requireNotNull(service), proposed) { actual ->
                    WakeReplyPermit.bind(ReplyGate.Decision.Allowed, actual.copy(body = "Different text"))
                }
                assertEquals(AutopilotReplySender.Outcome.NotAllowed, mismatch)

                val outcome = AutopilotReplySender.send(requireNotNull(service), proposed) { actual ->
                    WakeReplyPermit.bind(ReplyGate.Decision.Allowed, actual)
                }
                assertEquals("The send outcome was $outcome", AutopilotReplySender.Outcome.Sent, outcome)

                var observed = false
                var logcat = ""
                val logDeadline = System.currentTimeMillis() + 20_000
                while (System.currentTimeMillis() < logDeadline) {
                    val stream = instrumentation.uiAutomation.executeShellCommand("logcat -d -s StandInReply")
                    logcat = ParcelFileDescriptor.AutoCloseInputStream(stream).bufferedReader().use { it.readText() }
                    if (logcat.contains("text=$text")) {
                        observed = true
                        break
                    }
                    delay(500)
                }
                assertTrue("The stand-in did not log text=$text; logcat:\n$logcat", observed)
            }
            else -> error("Unknown phase: $phase")
        }
    }
}
