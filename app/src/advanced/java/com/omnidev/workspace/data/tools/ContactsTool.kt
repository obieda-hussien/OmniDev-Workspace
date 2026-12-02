package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.data.auth.ContactsAccess
import kotlinx.coroutines.CancellationException

internal object ContactsTool {
    fun definitions() = listOf(ToolDefinition(
        name = "google_contacts",
        description = "Search separately approved saved Google Contacts on the exact selected account. Up to five names and one email each. Use only when the user explicitly requests this contacts search. No device address book, writes, messages, or exports.",
        parameters = listOf(
            ToolParameter("action", "string", "Only search_contacts.", required = true),
            ToolParameter("account", "string", "Exact Google account authorized for Contacts in Linked accounts.", required = true),
            ToolParameter("query", "string", "User-requested search text, 2 to 80 characters.", required = true)
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>): ToolExecutionResult {
        val search = ContactsReadPolicy.search(args)
            ?: return failed("Choose search_contacts, give the exact connected account and a 2 to 80 character query.")
        return try {
            ToolExecutionResult(ContactsAccess(context).search(search.account, search.query))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed("Contacts search was not confirmed. Check the selected account, the Contacts permission in Linked accounts, and this build's Google OAuth registration.")
        }
    }

    private fun failed(message: String) = ToolExecutionResult(message, isError = true, retryable = false)
}
