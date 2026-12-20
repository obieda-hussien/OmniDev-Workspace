package com.omnidev.workspace.domain.engine.completion

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `semantic_ui` and `ui_automation` both read and act, so the kind comes from the action, never the name.
 * If the tool were classified wholesale, a dump_tree-only run would earn implementation credit.
 */
class EvidenceKindsDeviceActionTest {

    private fun kind(action: String?) =
        EvidenceKinds.classify("semantic_ui", if (action == null) emptyMap() else mapOf("action" to action))

    @Test fun `device mutations are actions`() {
        val actions = listOf(
            "click", "long_click", "type", "force_click", "force_long_click", "force_type",
            "tap_xy", "swipe", "scroll", "scroll_to", "smart_fill", "chain", "chain_steps",
            "back", "home", "recents", "macro_play", "record_start", "record_stop", "auto_enable"
        )
        for (action in actions) {
            assertEquals(action, EvidenceKinds.Kind.ACTION, kind(action))
            assertEquals(action.uppercase(), EvidenceKinds.Kind.ACTION, kind(action.uppercase()))
        }
    }

    @Test fun `device reads stay reads`() {
        val reads = listOf(
            "dump_tree", "get_summary", "find_element", "get_text", "describe", "verify", "wait_for",
            "macro_list", "screenshot"
        )
        for (action in reads) assertEquals(action, EvidenceKinds.Kind.READ, kind(action))
    }

    @Test fun `an unknown or missing action earns nothing`() {
        assertEquals(EvidenceKinds.Kind.OTHER, kind("frobnicate"))
        assertEquals(EvidenceKinds.Kind.OTHER, kind(""))
        assertEquals(EvidenceKinds.Kind.OTHER, kind(null))
    }

    @Test fun `the tool name alone is not an action`() {
        assertEquals(EvidenceKinds.Kind.OTHER, EvidenceKinds.classify("semantic_ui"))
        assertEquals(EvidenceKinds.Kind.OTHER, EvidenceKinds.classify("ui_automation"))
    }

    @Test fun `ui automation follows the same split`() {
        assertEquals(EvidenceKinds.Kind.ACTION, EvidenceKinds.classify("ui_automation", mapOf("action" to "tap")))
        assertEquals(EvidenceKinds.Kind.ACTION, EvidenceKinds.classify("ui_automation", mapOf("action" to "input_text")))
        assertEquals(EvidenceKinds.Kind.READ, EvidenceKinds.classify("ui_automation", mapOf("action" to "dump_screen")))
        assertEquals(EvidenceKinds.Kind.OTHER, EvidenceKinds.classify("ui_automation", mapOf("action" to "warp")))
    }
}
