package com.omnidev.workspace.data.vault

import org.junit.Assert.*
import org.junit.Test

class VaultCardSelectorAuditTest {
    private val paymentCard = FinanceVaultRecord(
        id = "card-1",
        issuer = "Redot Pay",
        kind = FinanceVaultRecord.Kind.PAYMENT_CARD,
        lastFour = "9865",
        hasCardDetails = true
    )

    @Test
    fun `every selector field has a distinct key and a distinct non-blank label`() {
        val fields = VaultCardSelector.Field.entries
        assertEquals(4, fields.size)
        assertEquals(fields.size, fields.map { it.key }.toSet().size)
        assertEquals(fields.size, fields.map { it.label }.toSet().size)
        fields.forEach { field ->
            assertTrue("key blank for $field", field.key.isNotBlank())
            assertTrue("label blank for $field", field.label.isNotBlank())
        }
    }

    @Test
    fun `autocomplete maps every field to a distinct non-blank token and CVV uses the exact cc-csc token`() {
        val fields = VaultCardSelector.Field.entries
        val tokens = fields.map(VaultFillPolicy::autocomplete)
        assertEquals(fields.size, tokens.toSet().size)
        tokens.forEach { token -> assertTrue("autocomplete token blank", token.isNotBlank()) }

        assertEquals("cc-number", VaultFillPolicy.autocomplete(VaultCardSelector.Field.NUMBER))
        assertEquals("cc-name", VaultFillPolicy.autocomplete(VaultCardSelector.Field.HOLDER))
        assertEquals("cc-exp", VaultFillPolicy.autocomplete(VaultCardSelector.Field.EXPIRY))
        assertEquals("cc-csc", VaultFillPolicy.autocomplete(VaultCardSelector.Field.CVV))
    }

    @Test
    fun `parse accepts valid selector for each field key and rejects invalid issuer last four or field`() {
        VaultCardSelector.Field.entries.forEach { field ->
            val parsed = VaultCardSelector.parse("Redot Pay", "9865", field.key)
            assertNotNull("expected parse for ${field.key}", parsed)
            assertEquals(field, parsed!!.field)
        }

        assertNull("unknown field must be rejected", VaultCardSelector.parse("Redot Pay", "9865", "card_pin"))
        assertNull("blank issuer must be rejected", VaultCardSelector.parse("", "9865", "cvv"))
        assertNull("whitespace issuer must be rejected", VaultCardSelector.parse("   ", "9865", "cvv"))
        assertNull("invalid last four must be rejected", VaultCardSelector.parse("Redot Pay", "98a5", "cvv"))
        assertNull("short last four must be rejected", VaultCardSelector.parse("Redot Pay", "985", "cvv"))
        assertNull("missing field must be rejected", VaultCardSelector.parse("Redot Pay", "9865", null))
        assertNull("blank field must be rejected", VaultCardSelector.parse("Redot Pay", "9865", ""))
    }

    @Test
    fun `match returns the single matching payment card and refuses missing or ambiguous matches`() {
        val selector = VaultCardSelector.parse("redot pay", "9865", "cvv")!!

        val matched = selector.match(listOf(paymentCard))
        assertSame(paymentCard, matched)

        assertNull("no match must return null", selector.match(emptyList()))
        assertNull(
            "different card must not match",
            selector.match(listOf(paymentCard.copy(id = "other", lastFour = "1234")))
        )

        val ambiguous = listOf(
            paymentCard,
            paymentCard.copy(id = "card-2")
        )
        assertNull("ambiguous match must never pick one", selector.match(ambiguous))
    }

    @Test
    fun `request queue refuses replacement while active returns selector on consume and refuses cancelled or expired requests`() {
        val queue = VaultCardRequestQueue()
        val selector = VaultCardSelector.parse("Redot Pay", "9865", "cvv")!!
        val createdAt = 1_000L

        assertTrue(queue.offer(selector, createdAt))
        val active = queue.pending.value
        assertNotNull(active)
        assertFalse("second offer while active must be refused", queue.offer(selector, createdAt + 1))

        val consumed = queue.consumeFromLocalUi(active!!, createdAt + 10)
        assertSame(selector, consumed)

        assertTrue(queue.offer(selector, createdAt + 20))
        val cancelled = queue.pending.value!!
        queue.cancelFromLocalUi(cancelled)
        assertNull("cancelled request must not consume", queue.consumeFromLocalUi(cancelled, createdAt + 21))
        assertNull(queue.pending.value)

        assertTrue(queue.offer(selector, createdAt + 30))
        val expired = queue.pending.value!!
        assertNull(
            "expired request must not consume",
            queue.consumeFromLocalUi(expired, createdAt + 30 + VaultCardRequestQueue.TTL)
        )
        assertNull("expired request must be cleared", queue.pending.value)
    }

    @Test
    fun `fill target rejects non-canonical origin blank session and overlong url but accepts normal https url`() {
        val field = VaultCardSelector.Field.CVV

        assertNull("non-canonical origin must be rejected", VaultFillPolicy.target("http://shop.example.com/pay", "tab:1", field))
        assertNull("blank session id must be rejected", VaultFillPolicy.target("https://shop.example.com/pay", "", field))
        assertNull("whitespace session id must be rejected", VaultFillPolicy.target("https://shop.example.com/pay", "   ", field))

        val overlongUrl = "https://shop.example.com/" + "a".repeat(2048)
        assertTrue("test setup must exceed 2048 chars", overlongUrl.length > 2048)
        assertNull("url longer than 2048 chars must be rejected", VaultFillPolicy.target(overlongUrl, "tab:1", field))

        val target = VaultFillPolicy.target("https://shop.example.com/pay", "tab:1", field)
        assertNotNull("normal https url must be accepted", target)
        assertEquals("https://shop.example.com", target!!.origin)
        assertEquals("https://shop.example.com/pay", target.documentUrl)
        assertEquals("tab:1", target.sessionId)
        assertEquals(field, target.field)
    }

    @Test
    fun `fill grant consumes once for exact same target and refuses replay different target or expired consume`() {
        val field = VaultCardSelector.Field.CVV
        val target = VaultFillPolicy.target("https://shop.example.com/pay", "tab:1", field)!!
        val issuedAt = 5_000L

        val grant = VaultFillPolicy.Grant(target, issuedAt)
        assertTrue("exact same target should consume once", grant.consume(target, issuedAt + 1))
        assertFalse("second consume must be refused", grant.consume(target, issuedAt + 2))

        val differentTarget = VaultFillPolicy.target("https://shop.example.com/pay", "tab:2", field)!!
        val grantForDifferent = VaultFillPolicy.Grant(target, issuedAt)
        assertFalse("different target must be refused", grantForDifferent.consume(differentTarget, issuedAt + 1))
        assertTrue("different target must not spend the grant", grantForDifferent.consume(target, issuedAt + 2))

        val expiredGrant = VaultFillPolicy.Grant(target, issuedAt)
        assertFalse("consume after 30 second window must be refused", expiredGrant.consume(target, issuedAt + 30_000L))
        assertFalse("expired grant must not be consumable after window", expiredGrant.consume(target, issuedAt + 30_001L))
    }
}
