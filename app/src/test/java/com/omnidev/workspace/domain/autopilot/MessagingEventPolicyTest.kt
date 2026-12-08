package com.omnidev.workspace.domain.autopilot

import org.junit.Assert.*
import org.junit.Test

class MessagingEventPolicyTest {
    @Test fun reactionsRemainUnsubscribedUntilDurableConsumptionExists() {
        assertFalse(MessagingEventPolicy.telegramUpdates.contains("message_reaction"))
        assertTrue(MessagingEventPolicy.telegramUpdates.containsAll(
            listOf("message", "callback_query", "business_connection", "business_message")))
    }

    @Test fun onlyTheConfiguredOwnerConversationIsAccepted() {
        val owner = "123@s.whatsapp.net"
        assertTrue(MessagingEventPolicy.acceptsWhatsAppConversation(owner, owner))
        assertFalse(MessagingEventPolicy.acceptsWhatsAppConversation(owner, "456@s.whatsapp.net"))
        assertFalse(MessagingEventPolicy.acceptsWhatsAppConversation("", ""))
        assertFalse(MessagingEventPolicy.acceptsWhatsAppConversation(owner, "123@g.us"))
        assertFalse(MessagingEventPolicy.acceptsWhatsAppConversation("123@g.us", "123@g.us"))
        assertFalse(MessagingEventPolicy.acceptsWhatsAppConversation("status@broadcast", "status@broadcast"))
    }
}
