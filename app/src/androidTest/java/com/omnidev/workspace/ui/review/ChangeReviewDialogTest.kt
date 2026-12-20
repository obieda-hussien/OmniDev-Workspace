package com.omnidev.workspace.ui.review

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.review.ActionRecord
import com.omnidev.workspace.data.review.SessionChangeLedger
import org.junit.Rule
import org.junit.Test

class ChangeReviewDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `actions without pending changes open directly on activity`() {
        val ledger = SessionChangeLedger().apply {
            recordAction(ActionRecord(id = "a1", sessionKey = 42, kind = ConfirmationKind.LEARNED_TASK, preview = "User approved LEARNED_TASK"))
        }
        compose.setContent {
            MaterialTheme {
                ChangeReviewDialog(ledger, 42, onDismiss = {}, initialTab = ReviewTab.ACTIVITY)
            }
        }
        compose.onNodeWithText("User approved LEARNED_TASK").assertExists()
        compose.onNodeWithText("Clear activity").assertExists()
        compose.onAllNodesWithText("All caught up").assertCountEquals(0)
    }
}
