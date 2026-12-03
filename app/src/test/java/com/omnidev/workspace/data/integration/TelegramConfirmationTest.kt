package com.omnidev.workspace.data.integration

import com.omnidev.workspace.core.policy.ConfirmationKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TelegramConfirmationTest {
    @Test fun onlyThePairedOwnerCanApproveExactlyOnce() = runBlocking {
        val owner = TelegramOwnerLinkStore.Owner(5, 5)
        val other = TelegramOwnerLinkStore.Owner(6, 6)
        val shown = CompletableDeferred<String>()
        val answers = mutableListOf<String>()
        val gate = TelegramConfirmation(
            showPrompt = { _, chatId, messageId, id, preview ->
                assertEquals(5L, chatId)
                assertEquals(12L, messageId)
                assertTrue(preview.contains("exact preview"))
                shown.complete(id)
                true
            },
            answerCallback = { _, _, text -> answers += text }
        )
        val result = async {
            gate.request(TelegramConfirmation.Run("test", owner, 12) { true },
                ConfirmationKind.ANDROID_INTENT, "exact preview", null)
        }
        val requestId = shown.await()
        val callback = JSONObject().put("id", "callback").put("data", "omni_approval:$requestId:yes")
        gate.accept("test", other, callback)
        assertFalse(result.isCompleted)
        gate.accept("test", owner, callback)
        assertTrue(result.await())
        gate.accept("test", owner, callback)
        assertEquals(1, answers.count { it == "Approved for this action only." })
    }

    @Test fun revokedPairingCannotReleasePendingAction() = runBlocking {
        val owner = TelegramOwnerLinkStore.Owner(5, 5)
        val shown = CompletableDeferred<String>()
        var authorized = true
        val gate = TelegramConfirmation(
            showPrompt = { _, _, _, id, _ -> shown.complete(id); true },
            answerCallback = { _, _, _ -> }
        )
        val result = async {
            gate.request(TelegramConfirmation.Run("test", owner, 12) { authorized },
                ConfirmationKind.ANDROID_INTENT, "preview", null)
        }
        val id = shown.await()
        val callback = JSONObject().put("id", "callback").put("data", "omni_approval:$id:yes")
        authorized = false
        gate.accept("test", owner, callback)
        assertFalse(result.isCompleted)
        result.cancel()
    }

    @Test fun uncertainPromptDeliveryCannotAuthorizeAction() = runBlocking {
        val gate = TelegramConfirmation(showPrompt = { _, _, _, _, _ -> false })
        assertFalse(gate.request(TelegramConfirmation.Run("test", TelegramOwnerLinkStore.Owner(5, 5), 12) { true },
            ConfirmationKind.ANDROID_INTENT, "preview", null))
    }
}
