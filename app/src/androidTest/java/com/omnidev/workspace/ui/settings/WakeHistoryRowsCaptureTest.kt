package com.omnidev.workspace.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.autopilot.AutopilotReplyReport
import com.omnidev.workspace.data.autopilot.AutopilotReplySender
import com.omnidev.workspace.data.autopilot.AutopilotRunHistoryStore
import com.omnidev.workspace.data.autopilot.WakeHistoryEntry
import com.omnidev.workspace.data.autopilot.WakeMoneyPolicy
import com.omnidev.workspace.ui.chat.saveChatPreview
import org.junit.Rule
import org.junit.Test

/**
 * Renders the wake history at the width the settings panel gives it and captures the image, so the length
 * of the line can be judged by looking at it rather than by counting characters.
 *
 * The entries are built through the real store, not written out by hand, so the picture shows what the
 * caps actually produce. A capture of uncapped strings would flatter the screen and prove nothing.
 */
class WakeHistoryRowsCaptureTest {
    @get:Rule val compose = createComposeRule()

    private fun store(): AutopilotRunHistoryStore {
        var snapshot: String? = null
        return AutopilotRunHistoryStore({ snapshot }, { snapshot = it })
    }

    private fun start(store: AutopilotRunHistoryStore, token: String) = store.start(
        WakeHistoryEntry(
            token = token,
            startedAtMs = 1_766_000_000_000L,
            packageName = "com.whatsapp",
            conversationLabel = "Sara",
            lateByMs = 180_000L,
            outcome = AutopilotRunHistoryStore.RUNNING,
            detail = "",
        )
    )

    private fun money(amount: String) = WakeMoneyPolicy.describe(
        toolName = "headless_browser",
        arguments = mapOf("action" to "checkout", "amount" to amount),
        isError = false,
        classification = null,
    )!!

    @Test
    fun capturesAWakeThatSpentMoneyWasRefusedAndKeptItsNotes() {
        val store = store()
        val runLine = "Answered the question about the order and left the receipt in the chat."
        start(store, "run-1")
        store.note("run-1", money("149.00 EGP"))
        store.note("run-1", "Not allowed: deleting a file is outside this task's scope.")
        store.finish("run-1", "COMPLETED", runLine)
        store.finish(
            "run-1", "COMPLETED",
            AutopilotReplyReport.detail(AutopilotReplySender.Outcome.NoLiveNotification, runLine),
        )
        start(store, "run-2")
        store.note("run-2", money("149.00 EGP"))
        store.finish("run-2", "COMPLETED", runLine)
        store.finish("run-2", "COMPLETED", AutopilotReplyReport.detail(AutopilotReplySender.Outcome.Sent, runLine))
        start(store, "run-3")
        val entries = store.read().sortedBy { it.token }

        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    WakeHistoryRows(entries = entries, onStop = {}, modifier = Modifier.testTag("wake-history"))
                }
            }
        }
        compose.onNodeWithText("Recent wakes").assertIsDisplayed()
        compose.onNodeWithTag("wake-history").assertIsDisplayed()
        saveChatPreview(compose, "wake-history", "wake-history.png")
    }
}
