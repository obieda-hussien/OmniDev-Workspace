package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.TasksAccess
import com.omnidev.workspace.data.auth.TasksPermission
import kotlinx.coroutines.CancellationException

internal object TasksTool {
    fun definitions() = listOf(ToolDefinition(
        name = "google_tasks",
        description = "On explicit owner request, read task lists and incomplete tasks or identify exact write targets " +
            "in one named list. Creating and completing require a separate enabled write permission and review. " +
            "No deletion, changes to list settings, or edits to assigned tasks. Never retry an unverified write automatically.",
        parameters = listOf(
            ToolParameter("action", "string", "Choose list_lists, list_tasks, list_write_targets, create_task or complete_task.",
                allowedValues = listOf(TasksReadPolicy.LISTS, TasksReadPolicy.TASKS, TasksWritePolicy.TARGETS,
                    TasksWritePolicy.CREATE, TasksWritePolicy.COMPLETE)),
            ToolParameter("account", "string", "Exact Google account authorized for Tasks in Linked accounts."),
            ToolParameter("list_title", "string", "Exact task list title from list_lists.",
                required = false, requiredForActions = listOf(TasksReadPolicy.TASKS, TasksWritePolicy.TARGETS)),
            ToolParameter("list_id", "string", "Exact list ID from list_write_targets.",
                required = false, requiredForActions = listOf(TasksWritePolicy.CREATE, TasksWritePolicy.COMPLETE)),
            ToolParameter("title", "string", "Exact title of one new task, up to 200 characters.",
                required = false, requiredForActions = listOf(TasksWritePolicy.CREATE)),
            ToolParameter("task_id", "string", "Exact unfinished task ID from list_write_targets.",
                required = false, requiredForActions = listOf(TasksWritePolicy.COMPLETE))
        )
    ))

    suspend fun execute(
        context: Context, args: Map<String, String>, gate: ConfirmationGate? = null
    ): ToolExecutionResult {
        return when (args["action"]) {
            TasksWritePolicy.TARGETS -> writeTargets(context, args)
            TasksWritePolicy.CREATE, TasksWritePolicy.COMPLETE -> {
                val mutation = TasksWritePolicy.mutation(args)
                    ?: return failed("Supply the exact account and list ID, plus a new title or exact task ID as required.")
                val access = TasksAccess(context, TasksPermission.WRITE)
                reviewedChange(mutation, gate, access::preview, access::change)
            }
            else -> read(context, args)
        }
    }

    private suspend fun writeTargets(context: Context, args: Map<String, String>): ToolExecutionResult = try {
        val selection = TasksReadPolicy.selection(args + ("action" to TasksReadPolicy.TASKS))
        if (selection?.title == null) failed("Choose the exact connected account and named task list.")
        else ToolExecutionResult(TasksAccess(context, TasksPermission.WRITE).writeTargets(selection.email, selection.title))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        failed("Could not verify the exact Tasks list and write permission. Check Linked accounts.")
    }

    private suspend fun read(context: Context, args: Map<String, String>): ToolExecutionResult {
        val selection = TasksReadPolicy.selection(args)
            ?: return failed("Choose an approved Tasks read action, exact connected account and list title when required.")
        return try {
            ToolExecutionResult(TasksAccess(context).read(selection.email, selection.title))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed("Google Tasks read was not confirmed. Check the selected account, Tasks permission, and this build's OAuth registration.")
        }
    }

    internal suspend fun reviewedChange(
        request: TasksWritePolicy.Mutation,
        gate: ConfirmationGate?,
        preview: suspend (TasksWritePolicy.Mutation) -> TasksAccess.Preview,
        change: suspend (TasksWritePolicy.Mutation, TasksAccess.Preview) -> String
    ): ToolExecutionResult {
        if (gate == null) return failed("No local Tasks approval interface is available.", "USER_ACTION_REQUIRED")
        var attempted = false
        return try {
            val approved = preview(request)
            val intent = if (request.taskId != null) {
                "Complete: [${requireNotNull(approved.task).title}] (task ID: ${request.taskId})"
            } else "Create task: [${requireNotNull(request.title)}]"
            val summary = "Google Tasks account: ${request.email}\nList: [${approved.listTitle}] (ID: ${request.listId})\n$intent"
            if (!gate.request(ConfirmationKind.CONNECTED_APP_ACTION, summary, null)) {
                return failed("Task change was not approved. Nothing changed.", "USER_ACTION_REQUIRED")
            }
            attempted = true
            val id = change(request, approved)
            ToolExecutionResult("Google Tasks confirmed ${if (request.taskId == null) "creation" else "completion"}. Task ID: $id.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (attempted) failed("Task change was not verified. Check Google Tasks before trying again.", "GOOGLE_TASKS_OUTCOME_UNKNOWN")
            else failed("Could not verify the Tasks write permission and exact target. Nothing was changed.")
        }
    }

    private fun failed(message: String, classification: String? = null) =
        ToolExecutionResult(message, isError = true, classification = classification, retryable = false)
}
