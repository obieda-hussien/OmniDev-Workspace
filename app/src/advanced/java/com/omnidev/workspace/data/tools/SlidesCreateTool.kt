package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.auth.SlidesCreateAccess
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import java.util.Locale

internal object SlidesCreateTool {
    fun definitions(): List<ToolDefinition> = listOf(ToolDefinition(
        name = SlidesCreatePolicy.TOOL,
        description = "Create one blank Google Slides presentation in the linked account's My Drive after exact owner approval. No edits or sharing.",
        parameters = listOf(
            ToolParameter("account", "string", "Exact account with Slides creation permission enabled.", required = true),
            ToolParameter("title", "string", "Exact single-line presentation title, up to 200 characters.", required = true)
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>, gate: ConfirmationGate?): ToolExecutionResult {
        val account = args["account"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val title = SlidesCreatePolicy.title(args["title"])
        if (!DriveReadPolicy.validEmail(account) || title == null ||
            args.keys.any { it !in setOf("account", "title") }) {
            return ToolExecutionResult("Supply only the exact linked account and the single-line presentation title.", true,
                classification = "INVALID_TOOL_ARGUMENTS")
        }
        val preview = "Create one blank Google Slides presentation in My Drive. No sharing or publication.\nAccount: $account\nTitle: $title"
        if (gate == null || ConsoleRedactor.text(preview) != preview) {
            return ToolExecutionResult("An exact approval preview is required. Do not include credentials in the title.", true,
                classification = "USER_ACTION_REQUIRED")
        }
        val access = SlidesCreateAccess(context)
        return when (val result = SlidesCreatePolicy.execute(
            grant = { access.generation(account) },
            approve = { gate.request(ConfirmationKind.CONNECTED_APP_ACTION, preview, null) },
            createOnce = { access.create(account, it, title) }
        )) {
            is SlidesCreatePolicy.Outcome.Created -> ToolExecutionResult(
                "Google confirmed creation of a blank presentation. Presentation ID: ${result.id}."
            )
            SlidesCreatePolicy.Outcome.PermissionRequired -> ToolExecutionResult(
                "Enable Google Slides creation for this account in Linked accounts.", true,
                classification = "USER_ACTION_REQUIRED"
            )
            SlidesCreatePolicy.Outcome.NotApproved -> ToolExecutionResult("No presentation was created: approval not granted.", true,
                classification = "USER_ACTION_REQUIRED")
            SlidesCreatePolicy.Outcome.Unverified -> ToolExecutionResult(
                "Google did not confirm creation. Check Google Slides before trying again.", true,
                classification = "GOOGLE_SLIDES_CREATE_UNVERIFIED", retryable = false
            )
        }
    }
}
