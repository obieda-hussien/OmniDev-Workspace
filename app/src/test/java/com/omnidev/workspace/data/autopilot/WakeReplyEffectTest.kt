package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeReplyEffectTest {
    private val recipient = WakeReplyRecipient("com.whatsapp", "a".repeat(64))
    private val effect = WakeReplyEffect(recipient, "Got it.\nThanks!")

    @Test fun replyPermitBindsBothIdentityAndExactText() {
        val dispatcher = mutableListOf<WakeReplyEffect>()
        val permit = requireNotNull(WakeReplyPermit.bind(ReplyGate.Decision.Allowed, effect))
        assertFalse(permit.dispatch(effect.copy(recipient = recipient.copy(conversationDigest = "b".repeat(64))), dispatcher::add))
        assertFalse(permit.dispatch(effect.copy(recipient = recipient.copy(packageName = "com.whatsapp.w4b")), dispatcher::add))
        assertFalse(permit.dispatch(effect.copy(body = "${effect.body} "), dispatcher::add))
        assertTrue(dispatcher.isEmpty())
        assertTrue(permit.dispatch(effect, dispatcher::add))
        assertEquals(listOf(effect), dispatcher)
    }

    @Test fun missingGrantIncompleteRecipientOrEmptyReplyHasNoPermit() {
        assertNull(WakeReplyPermit.bind(ReplyGate.Decision.NotCovered, effect))
        assertNull(WakeReplyPermit.bind(ReplyGate.Decision.NoInstruction, effect))
        assertNull(WakeReplyPermit.bind(ReplyGate.Decision.Allowed, effect.copy(body = " ")))
        assertNull(WakeReplyPermit.bind(ReplyGate.Decision.Allowed, effect.copy(recipient = recipient.copy(conversationDigest = "Riley"))))
    }
}
