package com.omnidev.workspace.data.mcp.server

import com.omnidev.workspace.data.accessibility.AccessibilityStateManager
import com.omnidev.workspace.data.accessibility.SemanticUITool
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.UiSnapshot
import com.omnidev.workspace.data.tools.evaluate
import com.omnidev.workspace.domain.mcp.server.DeviceActions
import com.omnidev.workspace.domain.mcp.server.DeviceSurface
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The three MCP tools on top of `semantic_ui`.
 *
 * Everything here is plumbing: the surface decides what is allowed and how a result is shaped, and the
 * tool does the acting and the goal check. The functions are injected so the protocol can be tested
 * without a device.
 */
class SemanticUiDeviceActions(
    private val actionsEnabled: () -> Boolean,
    private val deviceState: () -> DeviceSurface.DeviceState,
    private val execute: suspend (String, Map<String, String>) -> ToolExecutionResult = { action, params ->
        SemanticUITool.execute(action, params)
    },
    private val snapshot: () -> UiSnapshot = { SemanticUITool.currentSnapshot() }
) : DeviceActions {

    override suspend fun observe(arguments: JsonObject): DeviceActions.Outcome {
        if (!AccessibilityStateManager.isServiceConnected.value) return accessibilityOff()
        stateRefusal()?.let { return it }
        val full = (arguments["full"] as? JsonPrimitive)?.contentOrNull?.equals("true", ignoreCase = true) == true
        return DeviceSurface.shapeObserve(execute(if (full) "dump_tree" else "get_summary", emptyMap()))
    }

    override suspend fun act(arguments: JsonObject): DeviceActions.Outcome {
        if (!actionsEnabled()) {
            return DeviceActions.Outcome.failed(
                "ACTIONS_DISABLED",
                "Remote actions are off on the phone. Turn on \"Allow actions from a computer\" in Settings, or ask the user to do it."
            )
        }
        if (!AccessibilityStateManager.isServiceConnected.value) return accessibilityOff()
        stateRefusal()?.let { return it }
        val plan = DeviceSurface.planAct(arguments)
        if (plan is DeviceSurface.Plan.Invalid) return DeviceActions.Outcome.failed(plan.code, plan.message)
        plan as DeviceSurface.Plan.Call
        return DeviceSurface.shapeAct(plan, execute(plan.action, plan.params))
    }

    override suspend fun verify(arguments: JsonObject): DeviceActions.Outcome {
        if (!AccessibilityStateManager.isServiceConnected.value) return accessibilityOff()
        val plan = DeviceSurface.planVerify(arguments)
        if (plan is DeviceSurface.Plan.Invalid) return DeviceActions.Outcome.failed(plan.code, plan.message)
        plan as DeviceSurface.Plan.Call
        val goal = plan.postcondition
            ?: return DeviceActions.Outcome.failed("POSTCONDITION_REQUIRED", "device_verify needs a postcondition.")
        return DeviceSurface.shapeVerify(goal, goal.evaluate(snapshot()))
    }

    /** A locked phone or an off screen refuses the call before anything is planned or run. */
    private fun stateRefusal(): DeviceActions.Outcome? = DeviceSurface.deviceStateRefusal(deviceState())

    private fun accessibilityOff() = DeviceActions.Outcome.failed(
        "ACCESSIBILITY_OFF",
        "The Omni accessibility service is not connected, so there is no screen to read. Ask the user to enable it."
    )
}
