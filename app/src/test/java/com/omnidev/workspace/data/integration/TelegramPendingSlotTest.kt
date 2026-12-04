package com.omnidev.workspace.data.integration

import org.junit.Assert.*
import org.junit.Test

class TelegramPendingSlotTest {
    @Test fun exactOwnerAndMessageAreRequiredAndConsumptionIsOneShot() {
        val q = TelegramPendingSlot<String>(100L)
        assertTrue(q.offer(11L, 12L, 1L, "first", 100L))
        assertFalse(q.offer(11L, 12L, 2L, "replacement", 101L))
        assertNull(q.take(11L, 99L, 1L, 102L))
        assertNull(q.take(99L, 12L, 1L, 102L))
        assertNull(q.take(11L, 12L, 2L, 102L))
        assertEquals("first", q.take(11L, 12L, 1L, 103L)?.value)
        assertNull(q.take(11L, 12L, 1L, 104L))
    }

    @Test fun expiredAndCancelledRequestsCannotRun() {
        val q = TelegramPendingSlot<String>(100L)
        assertTrue(q.offer(11L, 12L, 1L, "first", 100L))
        assertEquals(1L, q.peek(11L, 12L, 199L)?.id)
        assertNull(q.take(11L, 12L, 1L, 200L))
        assertTrue(q.offer(11L, 12L, 2L, "replacement", 201L))
        assertTrue(q.clear())
        assertFalse(q.clear())
        assertNull(q.take(11L, 12L, 2L, 202L))
    }
}
