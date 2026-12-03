package com.omnidev.workspace.data.auth

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal object GmailTrashPolicy {
    const val MODIFY = "https://www.googleapis.com/auth/gmail.modify"
    enum class Operation(val action: String, val grant: String, val endpoint: String, val desired: Boolean) {
        TRASH("trash_message", "gmail_local_trash", "trash", true),
        RESTORE("restore_message", "gmail_local_restore", "untrash", false)
    }

    private val localGrants = Operation.entries.mapTo(mutableSetOf()) { it.grant }
    private val messageId = Regex("[A-Za-z0-9_-]{1,128}")
    private val historyId = Regex("[0-9]{1,30}")
    private const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
    private val identityScopes = setOf(EMAIL_SCOPE, "email", "openid")
    private val label = Regex("[A-Za-z0-9_-]{1,128}")

    enum class Outcome { ALREADY, NOT_APPROVED, PRECHECK_FAILED, STATE_CHANGED, CONFIRMED, UNVERIFIED }
    data class Snapshot(val id: String, val revision: String, val receivedMillis: Long, val trashed: Boolean)

    fun validId(id: String): Boolean = messageId.matches(id)
    fun oauthScopes(grants: Set<String>): Set<String> =
        grants.mapTo(mutableSetOf()) { if (it in localGrants) MODIFY else it }

    fun acceptMutationScopes(scopes: Collection<String>, requested: Set<String> = setOf(MODIFY)): Boolean =
        MODIFY in requested && scopes.containsAll(requested) &&
            (EMAIL_SCOPE in scopes || "email" in scopes) &&
            scopes.all { it in requested || it in identityScopes }

    fun snapshot(id: String, response: JSONObject): Snapshot? {
        if (!validId(id) || response.optString("id") != id) return null
        val revision = response.optString("historyId").takeIf(historyId::matches) ?: return null
        val received = response.optString("internalDate").toLongOrNull()?.takeIf { it in 0..253_402_300_799_999 }
            ?: return null
        if (response.has("labelIds") && response.optJSONArray("labelIds") == null) return null
        val labels = response.optJSONArray("labelIds")
        if ((labels?.length() ?: 0) > 200) return null
        var trashed = false
        if (labels != null) for (index in 0 until labels.length()) {
            val value = (labels.opt(index) as? String)?.takeIf(label::matches) ?: return null
            if (value == "TRASH") trashed = true
        }
        return Snapshot(id, revision, received, trashed)
    }

    suspend fun perform(
        op: Operation, id: String, read: suspend () -> JSONObject, approve: suspend (String) -> Boolean,
        send: suspend () -> Unit
    ): Outcome {
        val original = readSnapshot(id, read) ?: return Outcome.PRECHECK_FAILED
        if (original.trashed == op.desired) return Outcome.ALREADY
        val whenReceived = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(original.receivedMillis))
        val summary = if (op.desired) "Move one Gmail message to Trash. This is not permanent deletion."
            else "Restore one Gmail message from Trash."
        val state = if (original.trashed) "In Trash" else "Not in Trash"
        if (!approve("$summary\nMessage ID: $id\nReceived: $whenReceived\nCurrent state: $state")) {
            return Outcome.NOT_APPROVED
        }
        // Gmail has no conditional write token for trash/untrash. Re-check history immediately
        // before dispatch rather than mistaking that check for atomic compare-and-swap.
        if (readSnapshot(id, read) != original) return Outcome.STATE_CHANGED
        try {
            send()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The operation may have applied despite a transport failure. Read, never replay.
        }
        val observed = readSnapshot(id, read)
        return if (observed != null && observed.trashed == op.desired &&
            observed.revision != original.revision && observed.receivedMillis == original.receivedMillis) {
            Outcome.CONFIRMED
        } else Outcome.UNVERIFIED
    }

    private suspend fun readSnapshot(id: String, read: suspend () -> JSONObject): Snapshot? = try {
        snapshot(id, read())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
