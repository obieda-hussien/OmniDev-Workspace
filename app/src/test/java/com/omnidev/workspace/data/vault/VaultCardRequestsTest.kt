package com.omnidev.workspace.data.vault

import org.junit.Assert.*
import org.junit.Test

class VaultCardRequestsTest {
    private val full = FinanceVaultRecord("card", "Redot Pay", FinanceVaultRecord.Kind.PAYMENT_CARD, "9865", hasCardDetails = true)
    private val selector = VaultCardSelector.parse("redot pay", "9865", "cvv")!!

    @Test fun `selector requires masked exact identity and explicit field`() {
        assertSame(full, selector.match(listOf(full, full.copy(id = "other", lastFour = "1234"))))
        assertNull(selector.match(listOf(full, full.copy(id = "duplicate"))))
        assertNull(selector.match(listOf(full.copy(hasCardDetails = false))))
        assertNull(selector.match(listOf(full.copy(kind = FinanceVaultRecord.Kind.BANK_ACCOUNT))))
        assertNull(VaultCardSelector.parse("Redot Pay", "1234567890129865", "cvv"))
        assertNull(VaultCardSelector.parse("Redot Pay", "9865", "all"))
        assertEquals(VaultCardSelector.Field.CVV, selector.field)
        assertFalse(selector.toString().contains("9865"))
    }

    @Test fun `request cannot be replaced replayed or consumed after expiry`() {
        val queue = VaultCardRequestQueue()
        assertTrue(queue.offer(selector, 100))
        val first = queue.pending.value!!
        assertFalse(queue.offer(selector, 101))
        assertSame(selector, queue.consumeFromLocalUi(first, 102))
        assertNull(queue.consumeFromLocalUi(first, 103))
        assertTrue(queue.offer(selector, 104))
        val second = queue.pending.value!!
        assertNull(queue.consumeFromLocalUi(second, 104 + VaultCardRequestQueue.TTL))
        assertNull(queue.pending.value)
    }

    @Test fun `clock rollback and stale cancellation cannot authorize another request`() {
        val queue = VaultCardRequestQueue()
        assertTrue(queue.offer(selector, 100))
        val first = queue.pending.value!!
        assertNull(queue.consumeFromLocalUi(first, 99))
        assertTrue(queue.offer(selector, 101))
        val current = queue.pending.value!!
        queue.cancelFromLocalUi(first)
        assertSame(current, queue.pending.value)
        queue.cancelFromLocalUi(current)
        assertNull(queue.consumeFromLocalUi(current, 102))
    }
}
