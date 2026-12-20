package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.TierPolicy
import com.omnidev.workspace.core.policy.TierPolicyHolder
import com.omnidev.workspace.data.accessibility.SemanticUITool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppSemanticUiAvailabilityTest {

    @After
    fun tearDown() {
        TierPolicyHolder.install(stubPolicy("UNINITIALIZED"))
    }

    private fun stubPolicy(name: String) = object : TierPolicy {
        override val tier: String = name
        override val allowRoot = false
        override val allowShizuku = false
        override val allowAccessibility = false
        override val allowDeepSecurity = false
        override val allowDeviceAdminWipe = false
        override val allowLocalSlm = false
        override val allowSystemIntegration = false
        override val autoApproveConfirmations = false
        override fun confirmationGate(uiGate: ConfirmationGate): ConfirmationGate = uiGate
    }

    @Test
    fun `OEM hides semantic UI from availability and refusal guidance`() {
        TierPolicyHolder.install(stubPolicy("OEM"))

        assertFalse(WhatsAppTool.semanticUiAvailable())
        val refusal = WhatsAppTool.fallbackRefusalMessage("get_profile", WhatsAppTool.semanticUiAvailable())
        assertTrue(refusal.contains("app_manager_tool"))
        assertFalse(refusal.contains("semantic_ui"))
        assertFalse(refusal.contains("semanticui"))
    }

    @Test
    fun `Lite does not expose semantic UI`() {
        TierPolicyHolder.install(stubPolicy("LITE"))

        assertFalse(WhatsAppTool.semanticUiAvailable())
    }

    @Test
    fun `Pro availability follows semantic UI definitions`() {
        TierPolicyHolder.install(stubPolicy("PRO"))

        assertEquals(SemanticUITool.getToolDefinitions().isNotEmpty(), WhatsAppTool.semanticUiAvailable())
    }
}
