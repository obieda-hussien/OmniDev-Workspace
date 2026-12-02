package com.omnidev.workspace.data.integration

import org.junit.Assert.*
import org.junit.Test

class TelegramDelegationTest {
    @Test fun recognizesOwnerRequestFromTheTelegramTranscript() {
        val argument = TelegramDelegation.naturalRequest("@instinct_telegram_bot\n\nكلمه")!!
        assertEquals(TelegramDelegation.Request("@instinct_telegram_bot", "Hello!"),
            TelegramDelegation.parse(argument, "MyBot", 123))
        assertNull(TelegramDelegation.naturalRequest("I spoke with @instinct_telegram_bot today"))
        assertEquals(TelegramDelegation.Request("456", "Hello there"),
            TelegramDelegation.parse("456 Hello there", "MyBot", 123))
        for (target in listOf("@MYBOT", "123", "-456", "@some_human", "456 /start")) {
            assertNull(TelegramDelegation.parse(target, "MyBot", 123))
        }
    }

    @Test fun matchesOnlyNewMessagesFromTheSelectedPrivatePeer() {
        val session = TelegramDelegation.Session(TelegramOwnerLinkStore.Owner(1, 1), 2,
            "@example_bot", "Hello", 22, 40, 1_000)
        val incoming = TelegramDelegation.Incoming(22, 41, 22, "Hi")
        assertTrue(session.accepts(incoming))
        assertFalse(session.accepts(incoming.copy(chatId = 23)))
        assertFalse(session.accepts(incoming.copy(senderId = 23)))
        assertFalse(session.accepts(incoming.copy(messageId = 40)))
        val next = session.advance(incoming, 42, "How are you?")
        assertFalse(next.accepts(incoming))
        assertTrue(next.accepts(incoming.copy(messageId = 43)))
    }

    @Test fun closesOnFarewellAndOnlyAcceptsBoundedFollowUps() {
        assertTrue(TelegramDelegation.isFarewell("تمام شكرا"))
        assertFalse(TelegramDelegation.isFarewell("Thanks, can you send the details?"))
        assertEquals(TelegramDelegation.Decision.Close, TelegramDelegation.decision("""{"action":"close"}"""))
        assertEquals(TelegramDelegation.Decision.Reply("What time?"),
            TelegramDelegation.decision("""{"action":"reply","text":"What time?"}"""))
        assertNull(TelegramDelegation.decision("""{"action":"reply","text":"/start"}"""))
        assertNull(TelegramDelegation.decision("""{"action":"reply","text":"<omni_tool_call>private"}"""))
        assertNull(TelegramDelegation.decision("""{"action":"close"} extra"""))
        assertNull(TelegramDelegation.decision("""{"action":"send","chat_id":"123","text":"Hi"}"""))
    }

    @Test fun suppressesRawAndEscapedToolPayloadsAndDetectsStickerRequests() {
        assertEquals("", TelegramConversationPolicy.visibleReply(
            """&lt;omni\_tool\_call>{"name":"run_terminal","arguments":{"command":"ls"}}"""))
        assertEquals("Answer", TelegramConversationPolicy.visibleReply("Answer\n<omni_tool_call>\n<omni_tool_call>"))
        assertTrue(TelegramConversationPolicy.requestsSticker("ابعتلي  استيكر"))
        assertFalse(TelegramConversationPolicy.requestsSticker("ازاي ابعتلي استيكر؟"))
    }
}
