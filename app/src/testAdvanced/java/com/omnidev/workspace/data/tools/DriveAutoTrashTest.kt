package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ScopedAutoApproval
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DriveAutoTrashTest {
    private val account = "owner@example.org"
    private val id = "file_123"
    private val generation = "4f385c4e-203e-47b1-8fa5-77f75882a124"
    private fun privateFile() = JSONObject()
        .put("id", id).put("name", "Example").put("version", "42")
        .put("mimeType", "text/plain").put("trashed", false)
        .put("ownedByMe", true).put("shared", false)
        .put("capabilities", JSONObject().put("canTrash", true))

    @Test fun rejectsSharedDrivesFoldersAndMissingSafetyEvidence() {
        val conditions = listOf(
            privateFile().put("shared", true), privateFile().put("driveId", "team"),
            privateFile().put("mimeType", "application/vnd.google-apps.folder"),
            privateFile().put("mimeType", "application/vnd.google-apps.shortcut"),
            privateFile().put("ownedByMe", false), privateFile().put("trashed", true),
            privateFile().also { it.remove("capabilities") }
        )
        conditions.forEach { assertNull(DriveAutoTrash.boundTarget(account, id, generation, it)) }
    }

    @Test fun refreshedGrantOrProviderVersionCannotReuseAnOldRule() {
        val rule = ScopedAutoApproval { 1L }
        val op = DriveAutoTrash.operation
        val target = requireNotNull(DriveAutoTrash.boundTarget(account, id, generation, privateFile()))
        assertNull(rule.beginNativeReview(target, 100, 1))
        rule.setFromNativeUi(op, true)
        val ticket = requireNotNull(rule.beginNativeReview(target, 100, 1))
        assertNotNull(rule.finishNativeReview(ticket, true))
        val changed = requireNotNull(DriveAutoTrash.boundTarget(account, id, generation, privateFile().put("version", "43")))
        assertFalse(rule.consume(changed, true, true, true))
        val newGrant = requireNotNull(DriveAutoTrash.boundTarget(account, id, "4f385c4e-203e-47b1-8fa5-77f75882a125", privateFile()))
        assertFalse(rule.consume(newGrant, true, true, true))
        assertTrue(rule.consume(target, true, true, true))
        assertFalse(rule.consume(target, true, true, true))
    }
}
