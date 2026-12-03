package com.omnidev.workspace.data.vault

import org.junit.Assert.*
import org.junit.Test

class VaultFillPolicyTest {
    private val field = VaultCardSelector.Field.CVV
    private val target = VaultFillPolicy.target("https://shop.example.com/pay", "tab:1", field)!!

    @Test fun onlyExactDocumentSessionAndFieldCanConsumeApproval() {
        val grant = VaultFillPolicy.Grant(target, 100)
        assertFalse(grant.consume(target.copy(documentUrl = "https://shop.example.com/other"), 101))
        assertFalse(grant.consume(target.copy(sessionId = "tab:2"), 101))
        assertFalse(grant.consume(target.copy(field = VaultCardSelector.Field.NUMBER), 101))
        assertFalse(grant.consume(target.copy(origin = "https://other.example.com"), 101))
        assertTrue(grant.consume(target, 102))
        assertFalse(grant.consume(target, 103))
    }

    @Test fun expiredOrRolledBackApprovalCannotBeReused() {
        val expired = VaultFillPolicy.Grant(target, 100)
        assertFalse(expired.consume(target, 30100))
        assertFalse(expired.consume(target, 101))
        val rollback = VaultFillPolicy.Grant(target, 100)
        assertFalse(rollback.consume(target, 99))
        assertFalse(rollback.consume(target, 101))
        val revoked = VaultFillPolicy.Grant(target, 100)
        revoked.revoke()
        assertFalse(revoked.consume(target, 101))
    }

    @Test fun onlyValidHttpsTargetsAndExplicitPaymentHints() {
        assertNull(VaultFillPolicy.target("http://shop.example.com/pay", "tab:1", field))
        assertNull(VaultFillPolicy.target("https://user@shop.example.com/pay", "tab:1", field))
        assertNull(VaultFillPolicy.target("https://shop.example.com/pay", "", field))
        assertEquals("cc-csc", VaultFillPolicy.autocomplete(field))
        assertEquals("cc-number", VaultFillPolicy.autocomplete(VaultCardSelector.Field.NUMBER))
        assertEquals("cc-exp", VaultFillPolicy.autocomplete(VaultCardSelector.Field.EXPIRY))
        assertEquals("cc-name", VaultFillPolicy.autocomplete(VaultCardSelector.Field.HOLDER))
    }
}
