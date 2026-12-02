package com.omnidev.workspace.data.integration

import com.omnidev.workspace.core.policy.ConfirmationKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class TelegramConfirmation(
    private val showPrompt: (String, Long, Long, String, String) -> Boolean = TelegramPeerApi::approvalPrompt,
    private val answerCallback: (String, String, String) -> Unit = TelegramPeerApi::answerCallback
) {
    class Run(
        val token: String,
        val owner: TelegramOwnerLinkStore.Owner,
        val messageId: Long,
        val authorized: suspend () -> Boolean
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Run>
    }

    private data class Pending(val run: Run, val outcome: CompletableDeferred<Boolean>)
    private val pending = ConcurrentHashMap<String, Pending>()

    suspend fun request(run: Run, kind: ConfirmationKind, preview: String, diff: String?): Boolean {
        val text = buildString {
            append("Approve one action?\n").append(kind.name).append("\n\n").append(preview)
            if (!diff.isNullOrEmpty()) append("\n\n").append(diff)
        }
        if (text.length > 4_000 || !run.authorized()) return false
        val id = UUID.randomUUID().toString()
        val item = Pending(run, CompletableDeferred())
        pending[id] = item
        return try {
            if (!showPrompt(run.token, run.owner.chatId, run.messageId, id, text)) return false
            withTimeoutOrNull(90_000) { item.outcome.await() } == true && run.authorized()
        } finally {
            pending.remove(id, item)
        }
    }

    suspend fun accept(token: String, owner: TelegramOwnerLinkStore.Owner, callback: JSONObject) {
        val answerId = callback.optString("id")
        val data = callback.optString("data")
        val parts = data.split(':', limit = 3)
        if (answerId.isBlank() || parts.size != 3 || parts[0] != "omni_approval" || parts[2] !in setOf("yes", "no")) return
        val entry = pending[parts[1]]
        val matched = entry != null && entry.run.token == token && entry.run.owner == owner && entry.run.authorized()
        val resolved = matched && pending.remove(parts[1], entry) && entry.outcome.complete(parts[2] == "yes")
        val response = when {
            !resolved -> "This request has expired or was already answered."
            parts[2] == "yes" -> "Approved for this action only."
            else -> "Action denied."
        }
        answerCallback(token, answerId, response)
    }
}
