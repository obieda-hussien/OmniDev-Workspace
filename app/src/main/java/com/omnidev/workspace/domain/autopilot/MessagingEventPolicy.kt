package com.omnidev.workspace.domain.autopilot

/** Transport capabilities are explicit; receiving a reaction never creates a text command. */
internal object MessagingEventPolicy {
    val telegramUpdates = listOf(
        "message", "callback_query", "business_connection", "business_message", "message_reaction"
    )

    fun acceptsWhatsAppConversation(ownerJid: String, incomingJid: String): Boolean =
        ownerJid.isNotBlank() && incomingJid.isNotBlank() &&
            ownerJid == incomingJid && !incomingJid.endsWith("@g.us") &&
            !incomingJid.endsWith("@broadcast")
}
