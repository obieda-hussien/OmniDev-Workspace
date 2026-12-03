package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.data.auth.CalendarAccess
import kotlinx.coroutines.CancellationException

internal object CalendarTool {
    fun definitions() = listOf(ToolDefinition(
        name = "google_calendar",
        description = "Read upcoming event times and limited titles from a separately approved Google primary calendar. Read only; use only for explicit calendar requests. No edits, event creation or invitations.",
        parameters = listOf(
            ToolParameter("action", "string", "Only list_upcoming.", required = true),
            ToolParameter("account", "string", "Exact Google account authorized for Calendar in Linked accounts.", required = true)
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>): ToolExecutionResult {
        val email = CalendarReadPolicy.account(args)
            ?: return failed("Choose list_upcoming and give the exact connected Calendar account.")
        return try {
            ToolExecutionResult(CalendarAccess(context).upcoming(email))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed("Calendar read was not confirmed. Check the selected account, the Calendar permission in Linked accounts, and this build's Google OAuth registration.")
        }
    }

    private fun failed(message: String) = ToolExecutionResult(message, isError = true, retryable = false)
}
