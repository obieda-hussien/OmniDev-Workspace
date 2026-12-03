package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.data.auth.TasksAccess
import kotlinx.coroutines.CancellationException

internal object TasksTool {
    fun definitions() = listOf(ToolDefinition(
        name = "google_tasks",
        description = "Read separately approved Google Tasks metadata only for explicit Tasks requests. List task lists or incomplete tasks in one exact named list. No creation, edits or completion.",
        parameters = listOf(
            ToolParameter("action", "string", "Choose list_lists or list_tasks.",
                allowedValues = listOf(TasksReadPolicy.LISTS, TasksReadPolicy.TASKS)),
            ToolParameter("account", "string", "Exact Google account authorized for Tasks in Linked accounts."),
            ToolParameter("list_title", "string", "Exact task list title as returned by list_lists.",
                required = false, requiredForActions = listOf(TasksReadPolicy.TASKS))
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>): ToolExecutionResult {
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

    private fun failed(message: String) = ToolExecutionResult(message, isError = true, retryable = false)
}
