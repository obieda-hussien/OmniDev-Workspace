package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.autopilot.ReplyGate.Conversation
import com.omnidev.workspace.data.autopilot.ReplyGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A reply grant is bound to a conversation's digest, never to a display name: two chats can share a
 * name and a name can change.
 */
class ReplyGateTest {
    private val riley = "a".repeat(64)
    private val sam = "b".repeat(64)
    private val telegram = "org.telegram.messenger"
    private val whatsapp = "com.whatsapp"

    private fun decision(
        instruction: String?,
        packageName: String = telegram,
        digest: String? = riley,
        known: List<Conversation> = emptyList(),
    ) = ReplyGate.resolve(instruction, packageName, digest, known).decision

    @Test
    fun missingInstruction() {
        for (instruction in listOf(null, "", " \t\n")) {
            assertEquals(Decision.NoInstruction, decision(instruction))
        }
    }

    @Test
    fun appWideGrantUsesTheConversationApp() {
        val instruction = "reply to any Telegram message"
        assertEquals(Decision.Allowed, decision(instruction, telegram))
        assertEquals(Decision.NotCovered, decision(instruction, whatsapp))
        assertEquals(
            Decision.Allowed,
            decision("Reply to any message on WhatsApp.", whatsapp, digest = null),
        )
    }

    @Test
    fun narrowerUnrelatedAndNegatedInstructionsDoNotGrantEvenWhenTheChatIsGranted() {
        val granted = listOf(Conversation(riley, "Riley", granted = true))
        for (instruction in listOf(
            "do not reply",
            "reply only to my sister",
            "Summarize the conversation",
            "Do not reply to Riley",
            "Reply to Riley only on weekdays",
            "Do not reply to any Telegram message",
        )) {
            assertEquals(instruction, Decision.NotCovered, decision(instruction, known = granted))
        }
    }

    @Test
    fun aNameWithNoKnownConversationIsNotCovered() {
        assertEquals(Decision.NotCovered, decision("reply to Riley"))
    }

    @Test
    fun aNameThatResolvesToOneConversationBindsThatConversation() {
        val resolution = ReplyGate.resolve(
            "Please reply to rILEY.", telegram, riley, listOf(Conversation(riley, "Riley", false))
        )
        assertEquals(Decision.Allowed, resolution.decision)
        assertEquals(riley, resolution.bind?.digest)
    }

    @Test
    fun aNameSharedByTwoChatsIsNeverGuessed() {
        val resolution = ReplyGate.resolve(
            "reply to Riley", telegram, riley,
            listOf(Conversation(riley, "Riley", false), Conversation(sam, "Riley", false))
        )
        assertEquals(Decision.NotCovered, resolution.decision)
        assertNull(resolution.bind)
    }

    @Test
    fun aGrantBoundToOneChatDoesNotFireOnTheOtherChatWithTheSameName() {
        val known = listOf(Conversation(riley, "Riley", true), Conversation(sam, "Riley", false))
        assertEquals(Decision.NotCovered, decision("reply to Riley", digest = sam, known = known))
        assertEquals(Decision.Allowed, decision("reply to Riley", digest = riley, known = known))
    }

    @Test
    fun aGrantFollowsTheConversationThroughARename() {
        // The book keeps the name it was granted under, so the rename changes only the label shown.
        val renamed = listOf(Conversation(riley, "Riley Work", granted = true, grantLabel = "Riley"))
        assertEquals(Decision.Allowed, decision("reply to Riley", digest = riley, known = renamed))
    }

    @Test
    fun aConditionalInstructionIsNotReadAsAPlainGrant() {
        val granted = listOf(Conversation(riley, "Riley", granted = true, grantLabel = "Riley"))
        assertEquals(
            Decision.NotCovered,
            decision("Reply to Riley only on weekdays", digest = riley, known = granted)
        )
        assertEquals(
            Decision.NotCovered,
            decision("Do not reply to Riley", digest = riley, known = granted)
        )
    }

    @Test
    fun theNameIsMatchedWithoutRegardToCase() {
        val known = listOf(Conversation(riley, "Riley", false))
        assertEquals(Decision.Allowed, decision("Please reply to rILEY.", digest = riley, known = known))
    }

    @Test
    fun aGrantedChatDoesNotCoverADifferentConversation() {
        val known = listOf(Conversation(riley, "Riley", true))
        assertEquals(Decision.NotCovered, decision("reply to Riley", digest = sam, known = known))
    }

    @Test
    fun anUnknownDigestCannotBeMatched() {
        val granted = listOf(Conversation(riley, "Riley", true))
        assertEquals(Decision.NotCovered, decision("reply to Riley", digest = null, known = granted))
    }
}
