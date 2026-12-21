package com.omnidev.workspace.domain.mcp.server

import com.omnidev.workspace.data.tools.ActionPostcondition
import com.omnidev.workspace.data.tools.ParseOutcome
import com.omnidev.workspace.data.tools.PostconditionReport
import com.omnidev.workspace.data.tools.PostconditionVerdict
import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Translates the three MCP tools into `semantic_ui` calls and shapes what comes back, without touching
 * Android. The action vocabulary and the goal shapes are the internal ones, so an outside agent gets the
 * same verdict the phone's own model gets and never a bare ok.
 */
object DeviceSurface {

    val ACTIONS = setOf(
        "click", "long_click", "type", "force_click", "tap_xy", "swipe", "scroll", "back", "home", "recents"
    )

    /** The actions the internal tool refuses without a declared goal, kept identical here. */
    val GOAL_REQUIRED = setOf("click", "force_click", "tap_xy")

    /** What the phone looks like right before a call: the two states that make a remote action unsafe. */
    data class DeviceState(val locked: Boolean, val screenOn: Boolean)

    /**
     * The refusal for a phone that cannot be driven right now, or null when it can.
     *
     * Checked before the action rather than after it: a tap on a locked phone lands on the keyguard, and
     * a goal that only fails two seconds later reads to an outside agent as a click that missed.
     */
    fun deviceStateRefusal(state: DeviceState): DeviceActions.Outcome? = when {
        state.locked -> DeviceActions.Outcome.failed(
            "DEVICE_LOCKED",
            "The phone is locked, so nothing was attempted. Ask the user to unlock it, then call again.",
            receipt = "refused before action: device_locked"
        )
        !state.screenOn -> DeviceActions.Outcome.failed(
            "SCREEN_OFF",
            "The phone's screen is off, so nothing was attempted. Ask the user to wake it, then call again.",
            receipt = "refused before action: screen_off"
        )
        else -> null
    }

    sealed interface Plan {
        data class Call(
            val action: String,
            val params: Map<String, String>,
            val postcondition: ActionPostcondition?,
            val receipt: String
        ) : Plan

        data class Invalid(val code: String, val message: String) : Plan
    }

    fun planAct(arguments: JsonObject): Plan {
        val action = text(arguments, "action")?.lowercase()
            ?: return Plan.Invalid("MISSING_ACTION", "Provide action, one of ${ACTIONS.sorted().joinToString()}.")
        if (action !in ACTIONS) {
            return Plan.Invalid("UNKNOWN_ACTION", "'$action' is not an action this bridge exposes. Use one of ${ACTIONS.sorted().joinToString()}.")
        }

        val rawGoal = arguments["postcondition"]?.toString()
        val goal = if (rawGoal != null) {
            when (val parsed = ActionPostcondition.parse(rawGoal)) {
                is ParseOutcome.Invalid -> return Plan.Invalid("INVALID_POSTCONDITION", parsed.reason)
                is ParseOutcome.Parsed -> parsed.postcondition
            }
        } else if (action in GOAL_REQUIRED) {
            return Plan.Invalid(
                "POSTCONDITION_REQUIRED",
                "'$action' must declare what the screen will show afterwards: " + ActionPostcondition.SHAPES
            )
        } else {
            null
        }

        val nodeId = text(arguments, "node_id")
        val params = linkedMapOf<String, String>()
        when (action) {
            "click", "force_click", "long_click" -> {
                if (nodeId.isNullOrBlank()) return Plan.Invalid("MISSING_NODE_ID", "'$action' needs node_id from device_observe.")
                params["node_id"] = nodeId
            }
            "type" -> {
                if (nodeId.isNullOrBlank()) return Plan.Invalid("MISSING_NODE_ID", "type needs node_id from device_observe.")
                val value = text(arguments, "text") ?: return Plan.Invalid("MISSING_TEXT", "type needs text.")
                params["node_id"] = nodeId
                params["text"] = value
                text(arguments, "clear_first")?.let { params["clear_first"] = it }
            }
            "tap_xy" -> {
                val x = number(arguments, "x") ?: return Plan.Invalid("MISSING_COORDINATES", "tap_xy needs x and y.")
                val y = number(arguments, "y") ?: return Plan.Invalid("MISSING_COORDINATES", "tap_xy needs x and y.")
                params["x"] = x
                params["y"] = y
            }
            "swipe" -> {
                params["direction"] = text(arguments, "direction") ?: "forward"
                nodeId?.let { params["node_id"] = it }
            }
            "scroll" -> {
                nodeId?.let { params["node_id"] = it }
                text(arguments, "direction")?.let { params["direction"] = it }
            }
        }
        if (goal != null) params["postcondition"] = rawGoal!!
        return Plan.Call(action, params, goal, receipt(action, nodeId, goal))
    }

    fun planVerify(arguments: JsonObject): Plan {
        val rawGoal = arguments["postcondition"]?.toString()
            ?: return Plan.Invalid("POSTCONDITION_REQUIRED", "device_verify needs a postcondition: " + ActionPostcondition.SHAPES)
        return when (val parsed = ActionPostcondition.parse(rawGoal)) {
            is ParseOutcome.Invalid -> Plan.Invalid("INVALID_POSTCONDITION", parsed.reason)
            is ParseOutcome.Parsed -> Plan.Call("verify", emptyMap(), parsed.postcondition, "verify expect=${parsed.postcondition.label}")
        }
    }

    /** Stable receipt for a call: the same shape the phone's own ledger uses. */
    fun receipt(action: String, nodeId: String?, goal: ActionPostcondition?): String = buildString {
        append("action=").append(action)
        if (!nodeId.isNullOrBlank()) append(" node_id=").append(nodeId.uppercase())
        if (goal != null) append(" expect=").append(goal.label)
    }

    fun shapeAct(plan: Plan.Call, result: ToolExecutionResult): DeviceActions.Outcome {
        val report = result.postcondition
        val ok = !result.isError
        val body = buildJsonObject {
            put("ok", ok)
            put("action", plan.action)
            put("receipt", plan.receipt)
            result.classification?.let { put("classification", it) }
            report?.let {
                putJsonObject("goal") {
                    put("held", it.held)
                    put("expected", it.expected)
                    put("observed", it.observed)
                    put("elapsed_ms", it.elapsedMs)
                }
            }
            result.verification?.let { put("verification", it) }
            put("output", result.output)
            if (!ok && report != null && !report.held) {
                put("message", "The action ran but its goal was not observed. Read the screen before repeating it.")
            }
        }
        return DeviceActions.Outcome(ok, body)
    }

    fun shapeObserve(result: ToolExecutionResult): DeviceActions.Outcome = DeviceActions.Outcome(
        ok = !result.isError,
        body = buildJsonObject {
            put("ok", !result.isError)
            put("screen", result.output)
            result.classification?.let { put("classification", it) }
        }
    )

    fun shapeVerify(postcondition: ActionPostcondition, verdict: PostconditionVerdict): DeviceActions.Outcome {
        val held = verdict is PostconditionVerdict.Held
        val report: PostconditionReport = when (verdict) {
            is PostconditionVerdict.Held -> PostconditionReport(true, postcondition.expected, verdict.evidence, 0, postcondition.label)
            is PostconditionVerdict.Failed -> PostconditionReport(false, verdict.expected, verdict.observed, 0, postcondition.label)
        }
        return DeviceActions.Outcome(
            ok = held,
            body = buildJsonObject {
                put("ok", held)
                put("receipt", "verify expect=${postcondition.label}")
                putJsonObject("goal") {
                    put("held", report.held)
                    put("expected", report.expected)
                    put("observed", report.observed)
                }
                if (!held) put("message", "The goal does not hold on the current screen.")
            }
        )
    }

    private fun text(arguments: JsonObject, key: String): String? =
        (arguments[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun number(arguments: JsonObject, key: String): String? =
        (arguments[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.toFloatOrNull() != null }
}
