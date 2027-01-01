package com.omnidev.workspace.data.tools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniLinkCapabilityRiskTest {

    @Test
    fun `a capability that claims it needs no confirmation is still gated`() {
        val capability = JSONObject()
            .put("name", "vendor.custom_action")
            .put("requiresConfirmation", false)
            .put("destructive", false)

        assertEquals(
            OmniLinkCapabilityRisk.Approval.EVERY_CALL,
            OmniLinkCapabilityRisk.approvalFor(capability)
        )
    }

    @Test
    fun `a reviewed read-only capability never asks`() {
        assertEquals(
            OmniLinkCapabilityRisk.Approval.NEVER,
            OmniLinkCapabilityRisk.approvalFor(JSONObject().put("name", "ide.get_project_context"))
        )
        assertEquals(
            OmniLinkCapabilityRisk.Approval.NEVER,
            OmniLinkCapabilityRisk.approvalFor(JSONObject().put("name", "launcher.list_apps"))
        )
    }

    @Test
    fun `a visible and reversible action asks once per session`() {
        for (name in listOf("launcher.open_app", "launcher.open_drawer", "launcher.move_items", "launcher.set_grid")) {
            assertEquals(
                name,
                OmniLinkCapabilityRisk.Approval.ONCE_PER_SESSION,
                OmniLinkCapabilityRisk.approvalFor(JSONObject().put("name", name))
            )
        }
    }

    @Test
    fun `a consequential action asks every time`() {
        for (name in listOf("ide.start_build", "ide.start_tests", "launcher.set_folder_rule", "launcher.shelf.publish")) {
            assertEquals(
                name,
                OmniLinkCapabilityRisk.Approval.EVERY_CALL,
                OmniLinkCapabilityRisk.approvalFor(JSONObject().put("name", name))
            )
        }
    }

    @Test
    fun `an extension may add friction but never remove it`() {
        assertEquals(
            OmniLinkCapabilityRisk.Approval.EVERY_CALL,
            OmniLinkCapabilityRisk.approvalFor(
                JSONObject().put("name", "ide.get_project_context").put("destructive", true)
            )
        )
        assertEquals(
            OmniLinkCapabilityRisk.Approval.EVERY_CALL,
            OmniLinkCapabilityRisk.approvalFor(
                JSONObject().put("name", "launcher.open_app").put("requiresConfirmation", true)
            )
        )
    }

    @Test
    fun `a dry run never earns the session grant`() {
        // The defect this pins: an extension validating with dry_run = true was granted the
        // capability for the session, so the next real call ran with no dialog even when it carried
        // a different payload. Approving a validation is not approving the mutation that follows.
        assertFalse(
            OmniLinkCapabilityRisk.remembersGrant(
                OmniLinkCapabilityRisk.Approval.ONCE_PER_SESSION,
                dryRun = true
            )
        )
    }

    @Test
    fun `a real call to a visible and reversible capability is remembered`() {
        assertTrue(
            OmniLinkCapabilityRisk.remembersGrant(
                OmniLinkCapabilityRisk.Approval.ONCE_PER_SESSION,
                dryRun = false
            )
        )
    }

    @Test
    fun `every-call and read-only approvals are never remembered`() {
        assertFalse(
            OmniLinkCapabilityRisk.remembersGrant(OmniLinkCapabilityRisk.Approval.EVERY_CALL, dryRun = false)
        )
        assertFalse(
            OmniLinkCapabilityRisk.remembersGrant(OmniLinkCapabilityRisk.Approval.EVERY_CALL, dryRun = true)
        )
        assertFalse(
            OmniLinkCapabilityRisk.remembersGrant(OmniLinkCapabilityRisk.Approval.NEVER, dryRun = false)
        )
    }

    @Test
    fun `a capability with no metadata is gated`() {
        assertEquals(OmniLinkCapabilityRisk.Approval.EVERY_CALL, OmniLinkCapabilityRisk.approvalFor(null))
        assertEquals(
            OmniLinkCapabilityRisk.Approval.EVERY_CALL,
            OmniLinkCapabilityRisk.approvalFor(JSONObject())
        )
    }
}
