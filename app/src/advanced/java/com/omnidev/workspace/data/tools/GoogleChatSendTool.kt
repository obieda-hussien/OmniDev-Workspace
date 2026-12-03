package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.auth.GoogleChatSendAccess
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import java.util.Locale

internal object GoogleChatSendTool {
    fun definitions(): List<ToolDefinition> = listOf(ToolDefinition(
        name = "google_chat_send",
        description = "Send one exact text message to a specifically enabled, already joined, named Google Chat space. " +
            "Requires a fresh owner approval. No DMs, mentions, attachments, updates, or deletion.",
        parameters = listOf(
            ToolParameter("account", "string", "Exact account with send permission for this space.", required = true),
            ToolParameter("space", "string", "Exact enabled resource name: spaces/ID, never a URL.", required = true),
            ToolParameter("text", "string", "Exact single-line message to send, up to 1000 characters.", required = true)
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>, gate: ConfirmationGate?): ToolExecutionResult {
        val account = args["account"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val space = args["space"].orEmpty()
        val text = GoogleChatSendPolicy.text(args["text"])
        if (!DriveReadPolicy.validEmail(account) || GoogleChatSendPolicy.spaceId(space) == null ||
            text == null || args.keys.any { it !in setOf("account", "space", "text") }) {
            return denied("Supply the exact enabled account and spaces/ID, plus plain single-line text with no mentions.",
                "INVALID_TOOL_ARGUMENTS")
        }
        if (gate == null || ConsoleRedactor.text(text) != text) {
            return denied("Sending needs exact approval. Do not include credentials in a message.")
        }
        val access = GoogleChatSendAccess(context)
        return when (val outcome = GoogleChatSendPolicy.execute(
            generation = { access.generation(account, space) },
            target = { access.preview(account, space, it) },
            approve = { label ->
                val preview = "Send one message to a Google Chat space.\nAccount: $account\nSpace: $label ($space)\n\nExact message:\n$text"
                ConsoleRedactor.text(preview) == preview &&
                    gate.request(ConfirmationKind.CONNECTED_APP_ACTION, preview, null)
            },
            sendOnce = { binding, label -> access.send(account, space, binding, label, text) }
        )) {
            is GoogleChatSendPolicy.Outcome.Sent -> ToolExecutionResult(
                "Google Chat confirmed the message in the selected space. Resource: ${outcome.id}."
            )
            GoogleChatSendPolicy.Outcome.PermissionRequired -> denied("Enable sending for this Google account and exact named space in Linked accounts.")
            GoogleChatSendPolicy.Outcome.Unavailable -> denied("The account or already joined, named Google Chat space could not be verified. Nothing was sent.")
            GoogleChatSendPolicy.Outcome.NotApproved -> denied("This exact message was not approved. Nothing was sent.")
            GoogleChatSendPolicy.Outcome.Unverified -> denied(
                "Google Chat did not confirm the send. Check the space directly before trying again.", "GOOGLE_CHAT_SEND_UNVERIFIED"
            )
        }
    }

    private fun denied(message: String, classification: String = "USER_ACTION_REQUIRED") =
        ToolExecutionResult(message, isError = true, classification = classification, retryable = false)
}
