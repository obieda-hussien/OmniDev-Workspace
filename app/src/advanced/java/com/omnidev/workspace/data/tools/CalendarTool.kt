package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.CalendarAccess
import com.omnidev.workspace.data.auth.CalendarPermission
import kotlinx.coroutines.CancellationException

internal object CalendarTool {
    fun definitions() = listOf(ToolDefinition(
        name = "google_calendar",
        description = "Read upcoming events or, with separate approval, create one private timed event on the " +
            "selected Google account's primary calendar. No guests, invitations, edits, or deletions. " +
            "Never retry an event whose creation was not verified.",
        parameters = listOf(
            ToolParameter("action", "string", "list_upcoming or create_private_event.", required = true,
                allowedValues = listOf(CalendarReadPolicy.ACTION, CalendarCreatePolicy.ACTION)),
            ToolParameter("account", "string", "Exact Google account authorized for Calendar in Linked accounts.", required = true),
            ToolParameter("summary", "string", "One line, up to 120 characters.", required = false,
                requiredForActions = listOf(CalendarCreatePolicy.ACTION)),
            ToolParameter("start", "string", "Start in RFC3339 with seconds and explicit time offset.", required = false,
                requiredForActions = listOf(CalendarCreatePolicy.ACTION)),
            ToolParameter("end", "string", "End in RFC3339 with seconds and explicit time offset.", required = false,
                requiredForActions = listOf(CalendarCreatePolicy.ACTION))
        )
    ))

    suspend fun execute(
        context: Context, args: Map<String, String>, gate: ConfirmationGate? = null
    ): ToolExecutionResult {
        if (args["action"] == CalendarCreatePolicy.ACTION) return create(context, args, gate)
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

    private suspend fun create(
        context: Context, args: Map<String, String>, gate: ConfirmationGate?
    ): ToolExecutionResult {
        val event = CalendarCreatePolicy.parse(args, System.currentTimeMillis())
            ?: return failed("Specify an exact account, one-line summary, and future start/end with explicit offsets. " +
                "Only one event up to 24 hours in the next 366 days is supported; no guests.")
        val access by lazy { CalendarAccess(context, CalendarPermission.CREATE) }
        return approveCreate(event, gate, { access.createGrantVersion(event.account) }) {
            access.create(event, it)
        }
    }

    internal suspend fun approveCreate(
        event: CalendarCreatePolicy.Event,
        gate: ConfirmationGate?,
        grantVersion: suspend () -> String,
        submit: suspend (String) -> String
    ): ToolExecutionResult {
        return try {
            val generation = grantVersion()
            if (gate?.request(ConfirmationKind.CONNECTED_APP_ACTION, CalendarCreatePolicy.preview(event), null) != true) {
                return failed("Event creation was not approved. Nothing was created.", "USER_ACTION_REQUIRED")
            }
            val id = submit(generation)
            ToolExecutionResult("Google Calendar confirmed a private event with no invitations. Event ID: $id.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unknown: CalendarAccess.UnverifiedCreate) {
            failed("Calendar did not verify the creation request. Check the primary calendar before retrying. " +
                "Requested event ID: ${unknown.eventId}.", "REMOTE_WRITE_UNVERIFIED")
        } catch (_: Exception) {
            failed("Calendar create access is off or could not be verified. Enable Create private events in Linked accounts " +
                "for the exact Google account.", "USER_ACTION_REQUIRED")
        }
    }

    private fun failed(message: String, classification: String? = null) =
        ToolExecutionResult(message, isError = true, classification = classification, retryable = false)
}
