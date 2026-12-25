package com.omnidev.workspace.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.autopilot.AutopilotRunHistoryStore
import com.omnidev.workspace.data.autopilot.WakeHistoryEntry
import com.omnidev.workspace.ui.chat.saveChatPreview
import org.junit.Rule
import org.junit.Test

/**
 * Renders the wake history at the width the settings panel gives it and captures the image, so the length
 * of the line can be judged by looking at it rather than by counting characters.
 */
class WakeHistoryRowsCaptureTest {
    @get:Rule val compose = createComposeRule()

    private fun entry(
        token: String,
        outcome: String,
        notes: String,
        detail: String,
        lateByMs: Long = 0L,
    ) = WakeHistoryEntry(
        token = token,
        startedAtMs = 1_766_000_000_000L,
        packageName = "com.whatsapp",
        conversationLabel = "Sara",
        lateByMs = lateByMs,
        outcome = outcome,
        detail = detail,
        notes = notes,
    )

    @Test
    fun capturesAWakeThatSpentMoneyWasRefusedAndKeptItsNotes() {
        val entries = listOf(
            entry(
                token = "run-1",
                outcome = "COMPLETED",
                notes = "Spent: 149.00 EGP (checkout via headless_browser) • " +
                    "Not allowed: deleting a file is outside this task's scope.",
                detail = "Refused reply: no single live notification for the watched conversation. • " +
                    "Answered the question about the order and left the receipt in the chat.",
                lateByMs = 180_000L,
            ),
            entry(
                token = "run-2",
                outcome = "COMPLETED",
                notes = "Spent: 149.00 EGP (checkout via headless_browser)",
                detail = "Sent reply: current armed task allowed this exact conversation and outgoing text. • " +
                    "Answered the question about the order.",
            ),
            entry(
                token = "run-3",
                outcome = AutopilotRunHistoryStore.RUNNING,
                notes = "",
                detail = "",
            ),
        )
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
