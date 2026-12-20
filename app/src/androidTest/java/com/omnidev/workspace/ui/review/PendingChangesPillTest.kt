package com.omnidev.workspace.ui.review

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Rule
import org.junit.Test

class PendingChangesPillTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `pill follows active run state when no changes are pending`() {
        val processing = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                PendingChangesPill(emptyList(), processing.value, {}, {}, {})
            }
        }
        compose.onAllNodesWithText("Run in progress").assertCountEquals(0)
        compose.runOnIdle { processing.value = true }
        compose.onAllNodesWithText("Run in progress").assertCountEquals(1)
        compose.runOnIdle { processing.value = false }
        compose.onAllNodesWithText("Run in progress").assertCountEquals(0)
    }
}
