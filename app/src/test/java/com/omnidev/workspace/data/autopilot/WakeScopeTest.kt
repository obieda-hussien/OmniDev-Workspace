package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.tools.DeleteFileEffect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeScopeTest {
    @Test fun absoluteFileIsAnExactCaseSensitiveValue() {
        val scope = WakeScope.of("Delete /workspace/archive/report.txt")
        assertTrue(scope.allows(effect("/workspace/archive/report.txt")))
        assertFalse(scope.allows(effect("/workspace/archive/Report.txt")))
        assertFalse(scope.allows(effect("/workspace/archive/report.txt.bak")))
        assertFalse(scope.allows(effect("/workspace/archive/report.txt/child")))
    }

    @Test fun quotedAndLocalizedDirectivesPreserveTheValue() {
        assertTrue(WakeScope.of("delete \"/workspace/annual report.txt\"").allows(effect("/workspace/annual report.txt")))
        assertTrue(WakeScope.of("احذف /workspace/ملف.txt").allows(effect("/workspace/ملف.txt")))
    }

    @Test fun incidentalAndAmbiguousTargetsGrantNothing() {
        listOf("do not delete /workspace/report.txt", "delete the old files", "delete report.txt",
            "delete /workspace/report.txt if it looks old", "check /workspace/report.txt; delete the old file",
            "delete /workspace/report.txt or /workspace/other.txt", "pay 10 USD", "send to owner@example.test")
            .forEach { assertNull(it, WakeScope.of(it).delete) }
    }

    @Test fun queuedRunMustMatchCurrentArmedTask() {
        val armed = "delete /workspace/report.txt"
        val origin = "$armed\n\nEvent: A notification arrived"
        assertTrue(WakeScope.forRun(armed, origin).allows(effect("/workspace/report.txt")))
        assertNull(WakeScope.forRun(null, origin).delete)
        assertNull(WakeScope.forRun("delete /workspace/other.txt", origin).delete)
        assertNull(WakeScope.forRun(armed, armed).delete)
    }

    private fun effect(path: String) = requireNotNull(DeleteFileEffect.named(path))
}
