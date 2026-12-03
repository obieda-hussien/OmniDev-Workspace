package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.TasksAccess
import com.omnidev.workspace.data.auth.TasksPermission
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import kotlinx.coroutines.CancellationException

internal object TasksTool {
    fun definitions() = listOf(ToolDefinition(
        name = "google_tasks",
        description = "On explicit owner request, read Tasks lists/items or identify exact targets in one named list. " +
            "Creating/completing and deleting use separate default-off permissions. Always show the exact action for " +
            "approval. Delete only one personal task with no links or subtasks. Never automatically retry uncertain writes.",
        parameters = listOf(
            ToolParameter("action", "string", "Choose list_lists, list_tasks, list_write_targets, list_delete_targets, create_task, complete_task or delete_task.",
                allowedValues = listOf(TasksReadPolicy.LISTS, TasksReadPolicy.TASKS, TasksWritePolicy.TARGETS,
                    TasksWritePolicy.CREATE, TasksWritePolicy.COMPLETE, TasksDeletePolicy.TARGETS, TasksDeletePolicy.DELETE)),
            ToolParameter("account", "string", "Exact Google account authorized for Tasks in Linked accounts."),
            ToolParameter("list_title", "string", "Exact task list title from list_lists.",
                required = false, requiredForActions = listOf(TasksReadPolicy.TASKS, TasksWritePolicy.TARGETS, TasksDeletePolicy.TARGETS)),
            ToolParameter("list_id", "string", "Exact list ID from the matching target discovery action.",
                required = false, requiredForActions = listOf(TasksWritePolicy.CREATE, TasksWritePolicy.COMPLETE, TasksDeletePolicy.DELETE)),
            ToolParameter("title", "string", "Exact title of one new task, up to 200 characters.",
                required = false, requiredForActions = listOf(TasksWritePolicy.CREATE)),
            ToolParameter("task_id", "string", "Exact task ID from list_write_targets (complete) or list_delete_targets (delete).",
                required = false, requiredForActions = listOf(TasksWritePolicy.COMPLETE, TasksDeletePolicy.DELETE))
        )
    ))

    suspend fun execute(
        context: Context, args: Map<String, String>, gate: ConfirmationGate? = null
    ): ToolExecutionResult {
        return when (args["action"]) {
            TasksWritePolicy.TARGETS -> mutationTargets(context, args, deletion = false)
            TasksDeletePolicy.TARGETS -> mutationTargets(context, args, deletion = true)
            TasksDeletePolicy.DELETE -> {
                val target = TasksDeletePolicy.target(args)
                    ?: return failed("Specify one exact account, list ID and task ID; bulk or default-list deletion is unavailable.")
                val access = TasksAccess(context, TasksPermission.DELETE)
                reviewedDelete(target, gate, access::previewDelete, access::delete)
            }
            TasksWritePolicy.CREATE, TasksWritePolicy.COMPLETE -> {
                val mutation = TasksWritePolicy.mutation(args)
                    ?: return failed("Supply the exact account and list ID, plus a new title or exact task ID as required.")
                val access = TasksAccess(context, TasksPermission.WRITE)
                reviewedChange(mutation, gate, access::preview, access::change)
            }
            else -> read(context, args)
        }
    }

    private suspend fun mutationTargets(
        context: Context, args: Map<String, String>, deletion: Boolean
    ): ToolExecutionResult = try {
        val selection = TasksReadPolicy.selection(args + ("action" to TasksReadPolicy.TASKS))
        if (selection?.title == null) failed("Choose the exact connected account and named task list.")
        else if (deletion) ToolExecutionResult(TasksAccess(context, TasksPermission.DELETE).deleteTargets(selection.email, selection.title))
        else ToolExecutionResult(TasksAccess(context, TasksPermission.WRITE).writeTargets(selection.email, selection.title))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        failed("Could not verify the exact Tasks list and enabled permission. Check Linked accounts.")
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

    internal suspend fun reviewedDelete(
        target: TasksDeletePolicy.Target,
        gate: ConfirmationGate?,
        preview: suspend (TasksDeletePolicy.Target) -> TasksAccess.DeletePreview,
        remove: suspend (TasksDeletePolicy.Target, TasksAccess.DeletePreview) -> Unit
    ): ToolExecutionResult {
        if (gate == null) return failed("No interactive Tasks approval interface is available.", "USER_ACTION_REQUIRED")
        var attempted = false
        return try {
            val approved = preview(target)
            val summary = "Permanently delete one Google Task. This cannot be restored in Omni." +
                "\nAccount: ${target.email}\nList: [${approved.listTitle}] (ID: ${target.listId})" +
                "\nTask: [${approved.task.title}] (ID: ${target.taskId})"
            if (ConsoleRedactor.text(summary) != summary) {
                return failed("Could not safely display the exact deletion target. Nothing was deleted.", "USER_ACTION_REQUIRED")
            }
            if (!gate.request(ConfirmationKind.CONNECTED_APP_ACTION, summary, null)) {
                return failed("Task deletion was not approved. Nothing was deleted.", "USER_ACTION_REQUIRED")
            }
            attempted = true
            remove(target, approved)
            ToolExecutionResult("Google Tasks verified deletion of task ID ${target.taskId}.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (attempted) failed("Task deletion was not verified. Check Google Tasks before trying again.",
                "GOOGLE_TASKS_DELETE_OUTCOME_UNKNOWN")
            else failed("Could not verify the Tasks delete permission and exact eligible target. Nothing was deleted.")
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
