package com.omnidev.workspace.domain.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationWatchPolicyTest {
    private val started = 1_000_000L
    private val event = started + 1_000L
    private val now = event + 500L
    private val pkg = "com.whatsapp"
    private val identity = "a".repeat(64)
    private val rule = NotificationWatchRule(pkg, identity, started)

    @Test fun candidateRequiresSupportedPackageAndExactShortcutForDirectMessage() {
        assertTrue(NotificationWatchPolicy.acceptsCandidate(pkg, "valid", true))
        assertFalse(NotificationWatchPolicy.acceptsCandidate(pkg, "valid", false))
        assertFalse(NotificationWatchPolicy.acceptsCandidate("com.whatsapp.clone", "valid", true))
        assertFalse(NotificationWatchPolicy.acceptsCandidate(pkg, null, true))
        assertFalse(NotificationWatchPolicy.acceptsCandidate(pkg, " ", true))
        assertFalse(NotificationWatchPolicy.acceptsCandidate(pkg, "x".repeat(513), true))
    }

    @Test fun matchRequiresBothPackageAndExactConversationKey() {
        assertNull(NotificationWatchPolicy.match(rule, "org.telegram.messenger", identity, event, now))
        assertNull(NotificationWatchPolicy.match(rule, pkg, "b".repeat(64), event, now))
        assertNull(NotificationWatchPolicy.match(rule.copy(conversationKey = "bad"), pkg, "bad", event, now))
        val observed = NotificationWatchPolicy.match(rule, pkg, identity, event, now)!!
        assertEquals(1, observed.matchedCount)
        assertEquals(event, observed.lastMatchedAtMs)
    }

    @Test fun rejectsBeforeStartReplayAndOutOfOrderButAllowsAnotherNewMessage() {
        assertNull(NotificationWatchPolicy.match(rule, pkg, identity, started, now))
        val observed = NotificationWatchPolicy.match(rule, pkg, identity, event, now)!!
        assertNull(NotificationWatchPolicy.match(observed, pkg, identity, event, now))
        assertNull(NotificationWatchPolicy.match(observed, pkg, identity, event - 1, now))
        assertEquals(2, NotificationWatchPolicy.match(observed, pkg, identity, event + 1, now)?.matchedCount)
    }

    @Test fun ignoresStaleOrFutureEventsAndSaturatesTheWakeCount() {
        // The window is the caller's now. With the strict two-minute window this event is stale,
        // which is still the rule that refuses a stale repost...
        assertNull(
            NotificationWatchPolicy.match(
                rule, pkg, identity, event, event + 120_001L, maxEventAgeMs = 120_000L
            )
        )
        // ...and with the default generous window the same event is judged instead of dropped,
        // which is the change: a dozing phone delivers late and the wake still happens.
        assertNotNull(NotificationWatchPolicy.match(rule, pkg, identity, event, event + 120_001L))
        assertNull(NotificationWatchPolicy.match(rule, pkg, identity, now + 1, now))
        assertNull(NotificationWatchPolicy.match(rule.copy(matchedCount = -1), pkg, identity, event, now))
        val saturated = rule.copy(matchedCount = Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, NotificationWatchPolicy.match(saturated, pkg, identity, event, now)?.matchedCount)
    }
}
