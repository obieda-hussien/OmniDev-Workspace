package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.auth.FormsDraftAccess
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal object FormsDraftTool {
    fun definitions(): List<ToolDefinition> = listOf(ToolDefinition(
        name = "google_forms_write",
        description = "Create an unpublished Google Forms draft or delete one exact standalone text question after owner review. No publication, sharing or responses.",
        parameters = listOf(
            ToolParameter("account", "string", "Exact account with Forms draft permission enabled.", required = true),
            // Both actions the dispatch has. The schema requires it: the executor's null branch is a
            // defensive default for internal callers, not something the model may rely on, because
            // preflight refuses a call without it before the default could apply.
            ToolParameter("action", "string", "create_draft, or delete_question.",
                allowedValues = listOf("create_draft", "delete_question")),
            ToolParameter("title", "string", "Exact single-line title for create_draft, up to 200 characters.",
                required = false, requiredForActions = listOf("create_draft")),
            ToolParameter("form_id", "string", "Exact form ID for delete_question.",
                required = false, requiredForActions = listOf("delete_question")),
            ToolParameter("item_id", "string", "Exact form item ID for delete_question; not the questionId.",
                required = false, requiredForActions = listOf("delete_question"))
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>, gate: ConfirmationGate?): ToolExecutionResult {
        val account = args["account"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        // Normalised once here, so the branch compares the value the declared list accepts.
        val action = args["action"]?.lowercase(Locale.ROOT)?.trim()
        when (action) {
            "delete_question" -> return deleteQuestion(context, account, args, gate)
            null, "create_draft" -> Unit
            else -> return ToolExecutionResult("Unknown Forms action.", true, classification = "INVALID_TOOL_ARGUMENTS")
        }
        val title = FormsDraftPolicy.title(args["title"])
        if (!DriveReadPolicy.validEmail(account) || title == null ||
            args.keys.any { it !in setOf("account", "title", "action") }) {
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

    private suspend fun deleteQuestion(
        context: Context, account: String, args: Map<String, String>, gate: ConfirmationGate?
    ): ToolExecutionResult {
        val formId = args["form_id"].orEmpty()
        val itemId = args["item_id"].orEmpty()
        if (!DriveReadPolicy.validEmail(account) || !FormsQuestionPolicy.validId(formId) ||
            !FormsQuestionPolicy.validId(itemId) || args.keys != setOf("account", "action", "form_id", "item_id")) {
            return ToolExecutionResult("Supply the exact account, form ID and item ID.", true,
                classification = "INVALID_TOOL_ARGUMENTS")
        }
        if (gate == null) return ToolExecutionResult("Owner confirmation is required.", true,
            classification = "USER_ACTION_REQUIRED")
        val access = FormsDraftAccess(context)
        val failed = ToolExecutionResult(
            "Question deletion was not verified. Check the form before trying again.", true,
            classification = "GOOGLE_FORMS_DELETE_UNVERIFIED", retryable = false
        )
        return try {
            val grant = access.deleteGrant(account) ?: return ToolExecutionResult(
                "Enable Delete Forms questions separately for this account in Linked accounts.", true,
                classification = "USER_ACTION_REQUIRED"
            )
            val target = access.previewDelete(account, grant, formId, itemId) ?: return ToolExecutionResult(
                "No eligible unpublished standalone text question matched those IDs.", true,
                classification = "GOOGLE_FORMS_TARGET_INELIGIBLE", retryable = false
            )
            val preview = "Permanently delete one question from an unpublished form. This could affect previously collected responses.\nAccount: $account\n" +
                "Form: ${target.formTitle} ($formId)\nQuestion: ${target.questionTitle} ($itemId)"
            if (ConsoleRedactor.text(preview) != preview ||
                !gate.request(ConfirmationKind.CONNECTED_APP_ACTION, preview, null)) {
                return ToolExecutionResult("No question was deleted: exact approval not granted.", true,
                    classification = "USER_ACTION_REQUIRED")
            }
            if (access.deleteQuestion(account, grant, target)) {
                ToolExecutionResult("Google confirmed that item $itemId was removed from form $formId.")
            } else failed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed
        }
    }
}
