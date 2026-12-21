package com.omnidev.workspace.data.autopilot

import android.content.Context
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolParameter

/**
 * The agent's own path to the autopilot switch.
 *
 * Until now the standing task could only be written by a test: [AutopilotControl.arm] had no
 * production caller, so a woken run had nothing to run. This tool is the in-chat path the owner
 * asked for: a task that keeps running by itself once he says so. It writes the same record the
 * settings panel writes. The owner's switch still gates every wake, and his own limits still decide
 * whether a reply may be sent ([ReplyGate]); this tool only records what he asked for.
 */
object AutopilotArmTool {
    const val NAME = "autopilot_control"

    internal const val MAX_TASK_CHARS = 2_000
    internal const val MAX_INSTRUCTION_CHARS = 1_000

    /** What the agent asked the tool to do, before any storage is touched. */
    sealed interface Request {
        data class Arm(val task: String, val instruction: String?) : Request
        data object Disarm : Request
        data class Invalid(val reason: String) : Request
    }

    fun definitions(): List<ToolDefinition> = listOf(
        ToolDefinition(
            "autopilot_control",
            "Arm or disarm the owner's standing autopilot task. Arm only when the owner asked for " +
                "something to keep running by itself; the task text is what he sees in settings and " +
                "what every wake runs. Disarm when he asks to stop it.",
            listOf(
                ToolParameter(
                    "action", "string", "arm or disarm",
                    allowedValues = listOf("arm", "disarm")
                ),
                ToolParameter(
                    "task", "string",
                    "The standing task in the owner's own words. Required when arming.",
                    required = false
                ),
                ToolParameter(
                    "instruction", "string",
                    "What the owner allowed a wake to do, in his words, for example " +
                        "'reply to any Telegram message'. Omit when he set no limit.",
                    required = false
                )
            )
        )
    )

    fun parse(arguments: Map<String, String>): Request =
        when (val action = arguments["action"]?.trim()?.lowercase()) {
            null, "" -> Request.Invalid("action is required: arm or disarm")
            "disarm" -> Request.Disarm
            "arm" -> {
                val task = arguments["task"]?.trim().orEmpty()
                when {
                    task.isBlank() -> Request.Invalid("task is required when arming")
                    task.length > MAX_TASK_CHARS ->
                        Request.Invalid("task is longer than $MAX_TASK_CHARS characters")
                    else -> {
                        val instruction = arguments["instruction"]?.trim()?.takeIf { it.isNotEmpty() }
                        if (instruction != null && instruction.length > MAX_INSTRUCTION_CHARS) {
                            Request.Invalid("instruction is longer than $MAX_INSTRUCTION_CHARS characters")
                        } else {
                            Request.Arm(task, instruction)
                        }
                    }
                }
            }
            else -> Request.Invalid("action must be arm or disarm, not '$action'")
        }

    suspend fun execute(context: Context?, arguments: Map<String, String>): ToolExecutionResult {
        val app = context?.applicationContext
            ?: return ToolExecutionResult("Autopilot needs an application context.", isError = true)
        return when (val request = parse(arguments)) {
            is Request.Invalid -> ToolExecutionResult(request.reason, isError = true)

            Request.Disarm -> {
                AutopilotControl.disarm(app, "disarmed by the agent")
                ToolExecutionResult("Autopilot disarmed. No standing task is armed.")
            }

            is Request.Arm -> {
                AutopilotControl.arm(app, request.task, by = "agent", instruction = request.instruction)
                // A wake cannot run while the switch is off, so arming turns it on the way the
                // owner's own toggle does. The record still names the agent as the armer.
                AutopilotControl.setEnabled(app, true)
                ToolExecutionResult(
                    "Autopilot is armed and on. The owner was told which task is armed. It runs " +
                        "when a watched conversation posts a new message."
                )
            }
        }
    }
}
