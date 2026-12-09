package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.autopilot.ReplyGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyGateTest {
    private val digest = "a".repeat(64)
    private val telegram = "org.telegram.messenger"
    private val whatsapp = "com.whatsapp"

    @Test fun missingInstruction() {
        for (instruction in listOf(null, "", " \t\n")) {
            assertEquals(Decision.NoInstruction, ReplyGate.decide(instruction, telegram, "Riley"))
        }
    }

    @Test fun affirmativeDirectiveNamesTheWholeLabelIgnoringCase() {
        assertEquals(Decision.Allowed, ReplyGate.decide("Please reply to rILEY.", digest, "Riley"))
        assertEquals(Decision.NotCovered, ReplyGate.decide("Reply to Rileyson.", digest, "Riley"))
    }

    @Test fun appWidePermissionUsesTheConversationApp() {
        val instruction = "reply to any Telegram message"
        assertEquals(Decision.Allowed, ReplyGate.decide(instruction, telegram, "Riley"))
        assertEquals(Decision.NotCovered, ReplyGate.decide(instruction, whatsapp, "Riley"))
        assertEquals(Decision.NotCovered, ReplyGate.decide(instruction, whatsapp, "any Telegram message"))
        assertEquals(Decision.NotCovered, ReplyGate.decide(instruction, "com.facebook.orca", "Telegram"))
        assertEquals(
            Decision.Allowed,
            ReplyGate.decide("Reply to any message on WhatsApp.", whatsapp, null),
        )
    }

    @Test fun narrowerUnrelatedAndNegatedInstructionsDoNotGrant() {
        for (instruction in listOf(
            "do not reply",
            "reply only to my sister",
            "Summarize the conversation",
            "Do not reply to Riley",
            "Reply to Riley only on weekdays",
            "Do not reply to any Telegram message",
        )) {
            assertEquals(instruction, Decision.NotCovered, ReplyGate.decide(instruction, telegram, "Riley"))
        }
    }
}
