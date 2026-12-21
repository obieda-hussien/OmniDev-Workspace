package com.omnidev.workspace.domain.mcp.server

import com.omnidev.workspace.data.tools.ActionPostcondition
import com.omnidev.workspace.data.tools.PostconditionReport
import com.omnidev.workspace.data.tools.PostconditionVerdict
import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The device surface: what a computer is allowed to ask for, and what it gets back.
 *
 * These are the cases that keep the bridge honest: no action without a goal, no goal that the phone
 * already satisfies, and a verdict shaped as data rather than as a sentence.
 */
class DeviceSurfaceTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun args(raw: String): JsonObject = json.parseToJsonElement(raw).jsonObject

    @Test fun `an action outside the surface is refused`() {
        val plan = DeviceSurface.planAct(args("""{"action":"install_app","postcondition":{"appears":"x"}}"""))
        assertTrue(plan is DeviceSurface.Plan.Invalid)
        assertEquals("UNKNOWN_ACTION", (plan as DeviceSurface.Plan.Invalid).code)
    }

    @Test fun `a missing action is refused`() {
        val plan = DeviceSurface.planAct(args("""{"node_id":"N3"}"""))
        assertEquals("MISSING_ACTION", (plan as DeviceSurface.Plan.Invalid).code)
    }

    @Test fun `a click without a goal is refused before anything runs`() {
        val plan = DeviceSurface.planAct(args("""{"action":"click","node_id":"N3"}"""))
        assertEquals("POSTCONDITION_REQUIRED", (plan as DeviceSurface.Plan.Invalid).code)
    }

    @Test fun `a malformed goal is refused with the accepted shapes`() {
        val plan = DeviceSurface.planAct(args("""{"action":"click","node_id":"N3","postcondition":{"appears":"","disappears":"x"}}"""))
        assertEquals("INVALID_POSTCONDITION", (plan as DeviceSurface.Plan.Invalid).code)
    }

    @Test fun `a click carries its node and its goal to the tool`() {
        val plan = DeviceSurface.planAct(
            args("""{"action":"click","node_id":"n3","postcondition":{"appears":"Wi-Fi"}}""")
        ) as DeviceSurface.Plan.Call
        assertEquals("click", plan.action)
        assertEquals("n3", plan.params["node_id"])
        assertEquals("""{"appears":"Wi-Fi"}""", plan.params["postcondition"])
        assertEquals(ActionPostcondition.Appears("Wi-Fi"), plan.postcondition)
        assertEquals("action=click node_id=N3 expect=appears:Wi-Fi", plan.receipt)
    }

    @Test fun `typing needs a node and text`() {
        assertEquals(
            "MISSING_NODE_ID",
            (DeviceSurface.planAct(args("""{"action":"type","text":"hi"}""")) as DeviceSurface.Plan.Invalid).code
        )
        assertEquals(
            "MISSING_TEXT",
            (DeviceSurface.planAct(args("""{"action":"type","node_id":"N1"}""")) as DeviceSurface.Plan.Invalid).code
        )
        val plan = DeviceSurface.planAct(args("""{"action":"type","node_id":"N1","text":"hi"}""")) as DeviceSurface.Plan.Call
        assertEquals(mapOf("node_id" to "N1", "text" to "hi"), plan.params)
        assertNull(plan.postcondition)
    }

    @Test fun `a coordinate tap needs coordinates and a goal`() {
        assertEquals(
            "MISSING_COORDINATES",
            (DeviceSurface.planAct(args("""{"action":"tap_xy","postcondition":{"appears":"x"}}""")) as DeviceSurface.Plan.Invalid).code
        )
        val plan = DeviceSurface.planAct(
            args("""{"action":"tap_xy","x":540,"y":1200,"postcondition":{"disappears":"Loading"}}""")
        ) as DeviceSurface.Plan.Call
        assertEquals("540", plan.params["x"])
        assertEquals("1200", plan.params["y"])
        assertEquals("action=tap_xy expect=disappears:Loading", plan.receipt)
    }

    @Test fun `navigation and scrolling need no goal`() {
        val back = DeviceSurface.planAct(args("""{"action":"back"}""")) as DeviceSurface.Plan.Call
        assertTrue(back.params.isEmpty())
        assertEquals("action=back", back.receipt)

        val swipe = DeviceSurface.planAct(args("""{"action":"swipe"}""")) as DeviceSurface.Plan.Call
        assertEquals("forward", swipe.params["direction"])
    }

    @Test fun `a held goal is reported as data`() {
        val plan = DeviceSurface.planAct(
            args("""{"action":"click","node_id":"N3","postcondition":{"appears":"Wi-Fi"}}""")
        ) as DeviceSurface.Plan.Call
        val result = ToolExecutionResult(
            "✅ clicked [N3]; goal confirmed: 'Wi-Fi' appeared after 620ms",
            verification = "postcondition held: appears:Wi-Fi after 620ms",
            postcondition = PostconditionReport(true, "'Wi-Fi' on screen", "'Wi-Fi' appeared", 620, "appears:Wi-Fi")
        )
        val outcome = DeviceSurface.shapeAct(plan, result)
        assertTrue(outcome.ok)
        assertEquals("action=click node_id=N3 expect=appears:Wi-Fi", outcome.body["receipt"]!!.jsonPrimitive.content)
        val goal = outcome.body["goal"]!!.jsonObject
        assertTrue(goal["held"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("620", goal["elapsed_ms"]!!.jsonPrimitive.content)
    }

    @Test fun `a missed goal is an error with the comparison and the next step`() {
        val plan = DeviceSurface.planAct(
            args("""{"action":"click","node_id":"N3","postcondition":{"appears":"Wi-Fi"}}""")
        ) as DeviceSurface.Plan.Call
        val result = ToolExecutionResult(
            "POSTCONDITION_FAILED: clicked [N3] expecting 'Wi-Fi' on screen; after 2000ms showed: Network & internet",
            isError = true,
            classification = "POSTCONDITION_FAILED",
            retryable = false,
            verification = "postcondition failed: expected 'Wi-Fi' on screen",
            postcondition = PostconditionReport(false, "'Wi-Fi' on screen", "showed: Network & internet", 2000, "appears:Wi-Fi")
        )
        val outcome = DeviceSurface.shapeAct(plan, result)
        assertFalse(outcome.ok)
        val body = outcome.body
        assertEquals("POSTCONDITION_FAILED", body["classification"]!!.jsonPrimitive.content)
        assertFalse(body["goal"]!!.jsonObject["held"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(body["message"]!!.jsonPrimitive.content.contains("Read the screen before repeating it"))
    }

    @Test fun `an action without a goal reports no goal rather than inventing one`() {
        val plan = DeviceSurface.planAct(args("""{"action":"type","node_id":"N1","text":"hi"}""")) as DeviceSurface.Plan.Call
        val outcome = DeviceSurface.shapeAct(plan, ToolExecutionResult("✅ Typed into [N1]"))
        assertTrue(outcome.ok)
        assertFalse(outcome.body.containsKey("goal"))
    }

    @Test fun `verify needs a goal and reports the verdict`() {
        val invalid = DeviceSurface.planVerify(args("""{}"""))
        assertEquals("POSTCONDITION_REQUIRED", (invalid as DeviceSurface.Plan.Invalid).code)

        val plan = DeviceSurface.planVerify(args("""{"postcondition":{"appears":"Wi-Fi"}}""")) as DeviceSurface.Plan.Call
        assertEquals("verify expect=appears:Wi-Fi", plan.receipt)

        val held = DeviceSurface.shapeVerify(
            ActionPostcondition.Appears("Wi-Fi"),
            PostconditionVerdict.Held("'Wi-Fi' appeared")
        )
        assertTrue(held.ok)
        val missed = DeviceSurface.shapeVerify(
            ActionPostcondition.Appears("Wi-Fi"),
            PostconditionVerdict.Failed("'Wi-Fi' on screen", "showed: Network & internet")
        )
        assertFalse(missed.ok)
        assertEquals("showed: Network & internet", missed.body["goal"]!!.jsonObject["observed"]!!.jsonPrimitive.content)
    }

    @Test fun `a locked phone is refused before the action`() {
        val refusal = requireNotNull(
            DeviceSurface.deviceStateRefusal(DeviceSurface.DeviceState(locked = true, screenOn = true))
        )
        assertFalse(refusal.ok)
        assertEquals("DEVICE_LOCKED", refusal.body["error"]!!.jsonPrimitive.content)
        assertEquals("false", refusal.body["retryable"]!!.jsonPrimitive.content)
        assertEquals("refused before action: device_locked", refusal.body["receipt"]!!.jsonPrimitive.content)
    }

    @Test fun `an off screen is refused before the action`() {
        val refusal = requireNotNull(
            DeviceSurface.deviceStateRefusal(DeviceSurface.DeviceState(locked = false, screenOn = false))
        )
        assertFalse(refusal.ok)
        assertEquals("SCREEN_OFF", refusal.body["error"]!!.jsonPrimitive.content)
        assertEquals("false", refusal.body["retryable"]!!.jsonPrimitive.content)
        assertEquals("refused before action: screen_off", refusal.body["receipt"]!!.jsonPrimitive.content)
    }

    @Test fun `a refusal carries no goal and no wait`() {
        val body = requireNotNull(
            DeviceSurface.deviceStateRefusal(DeviceSurface.DeviceState(locked = true, screenOn = false))
        ).body
        assertNull(body["goal"])
        assertFalse(body.toString().contains("elapsed_ms"))
        assertTrue(body["message"]!!.jsonPrimitive.content.contains("nothing was attempted"))
    }

    @Test fun `an awake unlocked phone is not refused`() {
        assertNull(DeviceSurface.deviceStateRefusal(DeviceSurface.DeviceState(locked = false, screenOn = true)))
    }

    @Test fun `a well formed click is stopped by the lock and not by the plan`() {
        val plan = DeviceSurface.planAct(
            args("""{"action":"click","node_id":"N3","postcondition":{"appears":"Wi-Fi"}}""")
        )
        assertTrue(plan is DeviceSurface.Plan.Call)
        assertNotNull(DeviceSurface.deviceStateRefusal(DeviceSurface.DeviceState(locked = true, screenOn = true)))
    }
}
