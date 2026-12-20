package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A postcondition is a goal the runtime can check, not a sentence the model believes.
 *
 * These cases are the difference between "something changed" and "the thing I wanted is now true":
 * a goal the screen already satisfied proves nothing, and a node that vanished is not a state change.
 */
class ActionPostconditionTest {

    private fun parsed(raw: String): ActionPostcondition =
        (ActionPostcondition.parse(raw) as ParseOutcome.Parsed).postcondition

    private fun invalid(raw: String): String =
        (ActionPostcondition.parse(raw) as ParseOutcome.Invalid).reason

    private fun screen(vararg nodes: UiNode) = UiSnapshot("com.android.settings", nodes.toList())

    private fun node(
        id: String? = null,
        text: String = "",
        description: String = "",
        checked: Boolean = false
    ) = UiNode(id, text, description, checked = checked)

    @Test fun `a goal reads from the declared object`() {
        assertEquals(ActionPostcondition.Appears("Wi-Fi"), parsed("""{"appears":"Wi-Fi"}"""))
        assertEquals(ActionPostcondition.Disappears("Loading"), parsed("""{"disappears":"Loading"}"""))
        assertEquals(ActionPostcondition.NodeState("N3", "checked"), parsed("""{"node_state":{"node_id":"N3","state":"Checked"}}"""))
    }

    @Test fun `a malformed or ambiguous goal is refused before anything runs`() {
        assertTrue(invalid("").contains("postcondition is required"))
        assertTrue(invalid("Wi-Fi").contains("must be a JSON object"))
        assertTrue(invalid("""{"appears":"Wi-Fi","disappears":"Loading"}""").contains("exactly one goal"))
        assertTrue(invalid("""{}""").contains("named none"))
        assertTrue(invalid("""{"appears":"   "}""").contains("non-blank"))
        assertTrue(invalid("""{"node_state":{"node_id":"N3","state":"open"}}""").contains("Unknown state"))
        assertTrue(invalid("""{"node_state":{"node_id":"N3"}}""").contains("non-blank"))
        assertTrue(invalid("""{"node_state":"N3"}""").contains("must be an object"))
    }

    @Test fun `text that appears satisfies an appears goal and text that is missing does not`() {
        val appears = ActionPostcondition.Appears("Wi-Fi")
        assertTrue(appears.evaluate(screen(node(text = "Wi-Fi"))) is PostconditionVerdict.Held)

        val failed = appears.evaluate(screen(node(text = "Network & internet"))) as PostconditionVerdict.Failed
        assertEquals("'Wi-Fi' on screen", failed.expected)
        assertTrue(failed.observed.contains("Network & internet"))
    }

    @Test fun `a disappears goal fails while the text is still on screen`() {
        val disappears = ActionPostcondition.Disappears("Loading")
        assertTrue(disappears.evaluate(screen(node(text = "Loading"))) is PostconditionVerdict.Failed)
        assertTrue(disappears.evaluate(screen(node(text = "Ready"))) is PostconditionVerdict.Held)
    }

    @Test fun `a node state goal compares the state, not the presence of the node`() {
        val goal = ActionPostcondition.NodeState("N3", "checked")
        assertTrue(goal.evaluate(screen(node(id = "N3", text = "Wi-Fi", checked = true))) is PostconditionVerdict.Held)

        val unchecked = goal.evaluate(screen(node(id = "N3", text = "Wi-Fi", checked = false))) as PostconditionVerdict.Failed
        assertTrue(unchecked.observed.contains("unchecked"))
    }

    @Test fun `a node that left the screen is reported as gone, not as a failed state`() {
        val failed = ActionPostcondition.NodeState("N3", "checked").evaluate(screen(node(id = "N1", text = "Wi-Fi")))
            as PostconditionVerdict.Failed
        assertTrue(failed.observed.contains("no longer on the screen"))
    }

    @Test fun `an already true goal is visible to the caller so it can be refused`() {
        val goal = ActionPostcondition.Appears("Wi-Fi")
        val before = screen(node(text = "Wi-Fi"))
        assertTrue(goal.evaluate(before) is PostconditionVerdict.Held)
    }

    @Test fun `the ledger label names the same goal before and after the action`() {
        assertEquals("appears:Wi-Fi", ActionPostcondition.Appears("Wi-Fi").label)
        assertEquals("disappears:Loading", ActionPostcondition.Disappears("Loading").label)
        assertEquals("state:N3=checked", ActionPostcondition.NodeState("n3", "checked").label)
    }
}
