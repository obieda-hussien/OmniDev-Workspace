package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.data.auth.GoogleInfoAccess
import kotlinx.coroutines.CancellationException
import java.util.Locale

internal object GoogleInfoTool {
    private val account = ToolParameter("account", "string", "Exact account connected to this service.", required = true)

    fun definitions(): List<ToolDefinition> = listOf(
        ToolDefinition(name = "google_forms", description = "Read a specific Google form's title and questions. No submissions.",
            parameters = listOf(account, ToolParameter("form_id", "string", "Exact Google Forms ID, not a URL.", required = true))),
        ToolDefinition(name = "google_youtube", description = "List the linked Google account's own YouTube channels. No upload or publishing.",
            parameters = listOf(account)),
        ToolDefinition(name = "google_chat", description = "List Chat spaces for the linked Google account. No messages or sending.",
            parameters = listOf(account))
    )

    suspend fun execute(context: Context, tool: String, args: Map<String, String>): ToolExecutionResult {
        val service = GoogleInfoPolicy.Service.entries.firstOrNull { it.tool == tool }
            ?: return ToolExecutionResult("Unknown Google service.", true)
        val email = args["account"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val requestArgs = args - "account"
        if (!com.omnidev.workspace.data.auth.GmailAccess.validAddress(email) || GoogleInfoPolicy.request(tool, requestArgs) == null)
            return ToolExecutionResult("Supply the exact linked account and the required resource ID.", true, classification = "INVALID_TOOL_ARGUMENTS")
        return try {
            ToolExecutionResult(GoogleInfoAccess(context, service).read(email, requestArgs))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: GoogleInfoAccess.HttpFailure) {
            ToolExecutionResult("${service.label} returned HTTP ${failure.status}. No data was read. Check the API and account eligibility.", true)
        } catch (_: Exception) {
            ToolExecutionResult("${service.label} access could not be verified. Check its permission in Linked accounts.", true)
        }
    }
}
