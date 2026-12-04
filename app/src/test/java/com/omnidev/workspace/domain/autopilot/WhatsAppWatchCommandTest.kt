package com.omnidev.workspace.domain.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppWatchCommandTest {
    @Test fun transcriptRequestsExactWatchSetupAndDoesNotMasqueradeAsAnAlertOnlyRequest() {
        assertEquals(
            WhatsAppWatchCommand("instinct", requestedAutoReply = true),
            WhatsAppWatchCommand.parse("عايز اول ما يجي رسالة من instinct في واتساب ترد عليه و تقولي انت رديت قولت اي"),
        )
        assertEquals(WhatsAppWatchCommand("نور", false), WhatsAppWatchCommand.parse("تابعي رسايل نور على الواتس"))
    }

    @Test fun distinguishesWatchAndReplyInEnglish() {
        assertEquals(WhatsAppWatchCommand("Instinct", false), WhatsAppWatchCommand.parse("Watch messages from Instinct on WhatsApp"))
        assertEquals(WhatsAppWatchCommand("Instinct", true),
            WhatsAppWatchCommand.parse("When Instinct messages me on WhatsApp, automatically reply and tell me what you said."))
    }

    @Test fun doesNotTreatQuestionsCommandsToSendImmediatelyOrCombinedRequestsAsLocalSetup() {
        listOf(
            "Can you watch messages from Instinct on WhatsApp?",
            "Reply to Instinct on WhatsApp",
            "Send a message to Instinct on WhatsApp now",
            "Watch Instinct and Noor on WhatsApp",
            "Watch all on WhatsApp",
            "Watch group on WhatsApp",
            "Watch Instinct on Telegram",
            "Watch Instinct on WhatsApp and delete my files",
            "Watch Instinct on WhatsApp\nReply immediately",
            "@tool:whatsapp Watch Instinct on WhatsApp",
            "تابع الكل على واتساب",
            "تابع نور و يوسف على واتساب",
        ).forEach { assertNull(it, WhatsAppWatchCommand.parse(it)) }
    }

    @Test fun filtersExactDisplayLabelButNeverResolvesItToASendingAddress() {
        val command = WhatsAppWatchCommand("Instinct", true)
        assertTrue(command.acceptsCandidate("com.whatsapp", "instinct"))
        assertTrue(command.acceptsCandidate("com.whatsapp.w4b", "Instinct"))
        assertFalse(command.acceptsCandidate("com.whatsapp.clone", "Instinct"))
        assertFalse(command.acceptsCandidate("org.telegram.messenger", "Instinct"))
        assertFalse(command.acceptsCandidate("com.whatsapp", "Instinct support"))
        assertFalse(command.acceptsCandidate("com.whatsapp", "Instinct\u200D"))
    }
}
