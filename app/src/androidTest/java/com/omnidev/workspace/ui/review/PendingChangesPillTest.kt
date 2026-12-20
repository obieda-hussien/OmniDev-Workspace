package com.omnidev.workspace.ui.review

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runOnIdle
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
        compose.onNodeWithText("Run in progress").assertDoesNotExist()
        compose.runOnIdle { processing.value = true }
        compose.onNodeWithText("Run in progress").assertExists()
        compose.runOnIdle { processing.value = false }
        compose.onNodeWithText("Run in progress").assertDoesNotExist()
    }
}
