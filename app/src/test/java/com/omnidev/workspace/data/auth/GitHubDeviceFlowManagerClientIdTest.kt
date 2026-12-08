package com.omnidev.workspace.data.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubDeviceFlowManagerClientIdTest {
    @Test
    fun `blank client IDs are placeholders`() {
        assertTrue(GitHubDeviceFlowManager.isPlaceholderClientId(""))
        assertTrue(GitHubDeviceFlowManager.isPlaceholderClientId(" \t"))
    }

    @Test
    fun `the Models placeholder and mixed case markers are detected`() {
        assertTrue(GitHubDeviceFlowManager.isPlaceholderClientId(GitHubDeviceFlowManager.MODELS_CLIENT_ID))
        assertTrue(GitHubDeviceFlowManager.isPlaceholderClientId("exampleXxXx123"))
    }

    @Test
    fun `a configured client ID is accepted`() {
        assertFalse(GitHubDeviceFlowManager.isPlaceholderClientId("Ov23li1234567890abcd"))
    }

    @Test
    fun `the built in Copilot client ID passes the guard`() {
        assertFalse(GitHubDeviceFlowManager.isPlaceholderClientId(GitHubDeviceFlowManager.COPILOT_CLIENT_ID))
    }
}
