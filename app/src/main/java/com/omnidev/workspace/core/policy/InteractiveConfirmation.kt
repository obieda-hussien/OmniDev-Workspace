package com.omnidev.workspace.core.policy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Called from the main dispatcher by the confirmation host and tool gate. */
internal class InteractiveConfirmation {
    class Request(val kind: ConfirmationKind, val preview: String) {
        internal val decision = CompletableDeferred<Boolean>()
    }

    private val pending = MutableStateFlow<Request?>(null)
    val request = pending.asStateFlow()
    private var active = false
    private var hostGeneration = 0L

    fun setHostActive(value: Boolean) {
        active = value
        if (!value) {
            hostGeneration++
            pending.value?.let { resolve(it, false) }
        }
    }

    fun resolve(request: Request, approved: Boolean) {
        if (pending.value === request) request.decision.complete(active && approved)
    }

    suspend fun await(kind: ConfirmationKind, preview: String): Boolean {
        if (!active || pending.value != null || preview.isBlank() || preview.length > 12_000) return false
        val generation = hostGeneration
        val request = Request(kind, preview)
        pending.value = request
        return try {
            withTimeoutOrNull(45_000) { request.decision.await() } == true && active && generation == hostGeneration
        } finally {
            pending.value = null
        }
    }
}
