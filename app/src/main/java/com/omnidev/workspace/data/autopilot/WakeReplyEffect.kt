package com.omnidev.workspace.data.autopilot

/** Stable notification identity in the listener's own Android profile, not a display label. */
internal data class WakeReplyRecipient(val packageName: String, val conversationDigest: String)

/** The immutable payload checked at the same boundary that sends it. */
internal data class WakeReplyEffect(val recipient: WakeReplyRecipient, val body: String) {
    fun isValid(): Boolean = recipient.packageName.isNotBlank() &&
        recipient.conversationDigest.matches(DIGEST) && body.isNotBlank() && body.length <= MAX_BODY_CHARS

    // Don't expose private message text in accidental diagnostics.
    override fun toString(): String = "WakeReplyEffect(recipient=$recipient, bodyLength=${body.length})"

    private companion object {
        val DIGEST = Regex("[0-9a-f]{64}")
        const val MAX_BODY_CHARS = 8_000
    }
}

/** A policy result for this exact recipient AND this exact outgoing text. */
internal class WakeReplyPermit private constructor(private val effect: WakeReplyEffect) {
    fun dispatch(actual: WakeReplyEffect, send: (WakeReplyEffect) -> Unit): Boolean {
        if (actual != effect) return false
        send(actual)
        return true
    }

    companion object {
        fun bind(decision: ReplyGate.Decision, effect: WakeReplyEffect): WakeReplyPermit? =
            if (decision == ReplyGate.Decision.Allowed && effect.isValid()) WakeReplyPermit(effect) else null
    }
}
