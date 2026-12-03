package com.omnidev.workspace.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.filters.SdkSuppress
import com.omnidev.workspace.data.admin.CredentialInputGate
import com.omnidev.workspace.data.admin.DeviceAccessGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 30)
class FinanceVaultPrivacyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun mountedVaultBlocksAgentObservationAndReleasesItsGuardOnExit() {
        val shown = mutableStateOf(true)
        compose.setContent { MaterialTheme { if (shown.value) FinanceVaultScreen {} } }
        compose.runOnIdle {
            assertTrue(CredentialInputGate.entering)
            assertTrue(DeviceAccessGuard.check(compose.activity)?.contains("Local credential entry") == true)
            shown.value = false
        }
        compose.waitForIdle()
        assertFalse(CredentialInputGate.entering)
    }

    @Test fun vaultDoesNotUnlockOrReleaseAnotherProtectedFlow() {
        assertTrue(CredentialInputGate.acquire())
        try {
            val shown = mutableStateOf(true)
            compose.setContent { MaterialTheme { if (shown.value) FinanceVaultScreen {} } }
            compose.onNodeWithText("Unlock").assertIsNotEnabled()
            compose.runOnIdle { shown.value = false }
            compose.waitForIdle()
            assertTrue(CredentialInputGate.entering)
        } finally {
            CredentialInputGate.release()
        }
    }
}
