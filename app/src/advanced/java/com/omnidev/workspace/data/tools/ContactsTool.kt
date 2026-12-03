package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.ContactsAccess
import com.omnidev.workspace.data.auth.ContactsPermission
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object ContactsTool {
    private val actions = listOf(ContactsReadPolicy.ACTION, ContactsCreatePolicy.ACTION, ContactsUpdatePolicy.ACTION)

    fun definitions() = listOf(ToolDefinition(
        name = "google_contacts",
        description = "On explicit request, search saved Google Contacts or create or update one named contact with one email after approval. Separate per-account search and write grants. No device address book, deletion, messages, or exports.",
        parameters = listOf(
            ToolParameter("action", "string", "search_contacts, create_contact or update_contact.", required = true, allowedValues = actions),
            ToolParameter("account", "string", "Exact Google account authorized for this Contacts action in Linked accounts.", required = true),
            ToolParameter("query", "string", "User-requested search text, 2 to 80 characters.", required = false,
                requiredForActions = listOf(ContactsReadPolicy.ACTION)),
            ToolParameter("name", "string", "Full name to save for the contact.", required = false,
                requiredForActions = listOf(ContactsCreatePolicy.ACTION, ContactsUpdatePolicy.ACTION)),
            ToolParameter("email", "string", "One exact email address to save.", required = false,
                requiredForActions = listOf(ContactsCreatePolicy.ACTION, ContactsUpdatePolicy.ACTION)),
            ToolParameter("resource_name", "string", "One exact people/{id} from saved contact search.", required = false,
                requiredForActions = listOf(ContactsUpdatePolicy.ACTION))
        )
    ))

    suspend fun execute(context: Context, args: Map<String, String>, gate: ConfirmationGate? = null): ToolExecutionResult {
        if (args["action"] == ContactsUpdatePolicy.ACTION) {
            val update = ContactsUpdatePolicy.parse(args)
                ?: return failed("Choose update_contact and give the exact account, people/{id}, one name and one email.")
            if (gate == null) return failed("Contact update requires an in-app confirmation. Nothing was changed.")
            return try {
                val access = ContactsAccess(context, ContactsPermission.CREATE)
                val grant = withContext(Dispatchers.IO) { access.createGrantVersion(update.draft.account) }
                val before = access.inspect(update, grant) ?: return failed(
                    "No update. Use one saved contact with a single editable name and email."
                )
                when (approveAndUpdate(update, before, { gate.request(ConfirmationKind.CONNECTED_APP_ACTION, it, null) },
                    { access.update(update, before, grant) })) {
                    ContactsCreateOutcome.NOT_APPROVED -> failed("Contact update was not approved. Nothing was changed.")
                    ContactsCreateOutcome.DUPLICATE_OR_INCONCLUSIVE ->
                        failed("That email matched another contact or the duplicate check was inconclusive. Nothing was changed.")
                    ContactsCreateOutcome.UNVERIFIED ->
                        failed("Contact update was not verified. Check the current contact before requesting another attempt.")
                    ContactsCreateOutcome.CONFIRMED -> ToolExecutionResult("Google Contacts confirmed the reviewed contact update.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed("Could not prepare the contact update for this account. Check Contacts write access. No retry was made.")
            }
        }
        if (args["action"] == ContactsCreatePolicy.ACTION) {
            val draft = ContactsCreatePolicy.create(args)
                ?: return failed("Choose create_contact and give the exact connected account, one name and one email.")
            return try {
                val access = ContactsAccess(context, ContactsPermission.CREATE)
                val grant = withContext(Dispatchers.IO) { access.createGrantVersion(draft.account) }
                when (approveAndCreate(draft, { gate?.request(ConfirmationKind.CONNECTED_APP_ACTION, it, null) == true },
                    { access.create(draft, grant) })) {
                    ContactsCreateOutcome.NOT_APPROVED -> failed("Contact creation was not approved. Nothing was changed.")
                    ContactsCreateOutcome.DUPLICATE_OR_INCONCLUSIVE ->
                        failed("Google Contacts already matched that email or the duplicate check was inconclusive. No contact created.")
                    ContactsCreateOutcome.UNVERIFIED ->
                        failed("Contact creation was not verified. Check Google Contacts before requesting another attempt.")
                    ContactsCreateOutcome.CONFIRMED -> ToolExecutionResult("Google Contacts confirmed creation of the reviewed contact.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed("Contacts create access is unavailable. Check permission in Linked accounts. No retry was made.")
            }
        }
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

    internal suspend fun approveAndCreate(
        draft: ContactsCreatePolicy.Draft,
        approve: suspend (String) -> Boolean,
        send: suspend () -> ContactsCreateOutcome
    ): ContactsCreateOutcome {
        val preview = "Create one saved Google contact in ${draft.account}.\nName: ${draft.name}\nEmail: ${draft.email}\nNo message will be sent."
        if (ConsoleRedactor.text(preview) != preview || !approve(preview)) return ContactsCreateOutcome.NOT_APPROVED
        return send()
    }

    internal suspend fun approveAndUpdate(
        update: ContactsUpdatePolicy.Update,
        before: ContactsUpdatePolicy.Snapshot,
        approve: suspend (String) -> Boolean,
        send: suspend () -> ContactsCreateOutcome
    ): ContactsCreateOutcome {
        val preview = "Update one saved Google contact in ${update.draft.account} (${update.resourceName}).\n" +
            "Current name: ${before.displayName}\nCurrent email: ${before.email}\n" +
            "Replacement name: ${update.draft.name}\nReplacement email: ${update.draft.email}\n" +
            "The saved name components will be replaced by the displayed name. No message will be sent."
        if (ConsoleRedactor.text(preview) != preview || !approve(preview)) return ContactsCreateOutcome.NOT_APPROVED
        return send()
    }

    private fun failed(message: String) = ToolExecutionResult(message, isError = true, retryable = false)
}
