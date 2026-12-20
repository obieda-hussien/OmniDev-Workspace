package com.omnidev.workspace.ui.chat

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.domain.engine.ChatToolLoop

/**
 * Finalizes and persists the answer from Chat mode's queued/background completion path.
 * ChatToolLoop has already sanitized it with the request and this run's tool evidence.
 */
internal suspend fun persistQueuedRunAnswer(
    result: ChatToolLoop.Result,
    template: ChatMessage,
    persist: suspend (ChatMessage) -> Unit
): ChatMessage {
    val delivered = result.content.ifBlank {
        "I could not produce an answer for that. Try again, or rephrase it."
    }
    val saved = template.copy(
        content = delivered,
        executionRequest = result.request,
        titleReplyComplete = result.request == null
    )
    persist(saved)
    return saved
}
