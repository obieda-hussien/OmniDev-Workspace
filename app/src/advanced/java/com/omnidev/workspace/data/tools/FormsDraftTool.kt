package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.auth.FormsDraftAccess
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import java.util.Locale

internal object FormsDraftTool {
    fun definitions(): List<ToolDefinition> = listOf(ToolDefinition(
        name = "google_forms_write",
        description = "Create one blank unpublished Google Forms draft after owner review. No publication, sharing or responses.",
        parameters = listOf(
            ToolParameter("account", "string", "Exact account with Forms draft permission enabled.", required = true),
            ToolParameter("title", "string", "Exact single-line draft title, up to 200 characters.", required = true)
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>, gate: ConfirmationGate?): ToolExecutionResult {
        val account = args["account"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val title = FormsDraftPolicy.title(args["title"])
        if (!DriveReadPolicy.validEmail(account) || title == null ||
            args.keys.any { it !in setOf("account", "title") }) {
            return ToolExecutionResult("Supply only the exact linked account and the single-line draft title.", true,
                classification = "INVALID_TOOL_ARGUMENTS")
        }
        val preview = "Create one blank UNPUBLISHED Google Form. No responses or sharing.\nAccount: $account\nTitle: $title"
        if (gate == null || ConsoleRedactor.text(preview) != preview) {
            return ToolExecutionResult("An exact approval preview is required. Do not include credentials in the title.", true,
                classification = "USER_ACTION_REQUIRED")
        }
        val access = FormsDraftAccess(context)
        return when (val result = FormsDraftPolicy.execute(
            grant = { access.generation(account) },
            approve = { gate.request(ConfirmationKind.CONNECTED_APP_ACTION, preview, null) },
            createOnce = { access.create(account, it, title) }
        )) {
            is FormsDraftPolicy.Outcome.Created -> ToolExecutionResult(
                "Google confirmed a blank unpublished draft. Form ID: ${result.id}."
            )
            FormsDraftPolicy.Outcome.PermissionRequired -> ToolExecutionResult(
                "Enable Create Forms drafts for this account in Linked accounts.", true,
                classification = "USER_ACTION_REQUIRED"
            )
            FormsDraftPolicy.Outcome.NotApproved -> ToolExecutionResult("No form was created: approval not granted.", true,
                classification = "USER_ACTION_REQUIRED")
            FormsDraftPolicy.Outcome.Unverified -> ToolExecutionResult(
                "Google did not confirm the requested unpublished draft. Check Google Forms before trying again.", true,
                classification = "GOOGLE_FORMS_DRAFT_UNVERIFIED", retryable = false
            )
        }
    }
}
