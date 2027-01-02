package com.omnidev.workspace.data.tools

import com.omnilink.transport.PeerTrustRecord
import com.omnilink.transport.TransportTrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLinkTrustTest {

    private val hour = 60L * 60L * 1000L

    @Test
    fun `the trust until choice defaults to thirty days`() {
        val now = 1_000_000L

        assertEquals(now + 30 * 24 * hour, DesktopLinkTrust.expiryFor(null, now))
        assertEquals(now + 30 * 24 * hour, DesktopLinkTrust.expiryFor("", now))
        assertEquals(now + 30 * 24 * hour, DesktopLinkTrust.expiryFor("30d", now))
        assertEquals(now + 8 * hour, DesktopLinkTrust.expiryFor("8h", now))
        assertNull(DesktopLinkTrust.expiryFor("never", now))
    }

    @Test
    fun `an unrecognized choice is refused rather than treated as never`() {
        assertTrue(DesktopLinkTrust.isValidChoice(null))
        assertTrue(DesktopLinkTrust.isValidChoice("30d"))
        assertTrue(DesktopLinkTrust.isValidChoice(" NEVER "))
        assertFalse(DesktopLinkTrust.isValidChoice("forever"))
        assertFalse(DesktopLinkTrust.isValidChoice("1y"))
    }

    @Test
    fun `a record from before the bounded level is recognized as a legacy bare pin`() {
        assertTrue(DesktopLinkTrust.isLegacyBarePin(record(TransportTrustLevel.FIRST_PARTY)))
        assertFalse(
            DesktopLinkTrust.isLegacyBarePin(
                record(TransportTrustLevel.FIRST_PARTY, signers = setOf("abcd"))
            )
        )
        assertFalse(DesktopLinkTrust.isLegacyBarePin(record(TransportTrustLevel.TRUSTED_PARTNER)))
    }

    @Test
    fun `only a peer whose grants already fit is narrowed`() {
        // Every record here is a legacy FIRST_PARTY pin: the only level that is ever narrowed.
        // Passing TRUSTED_PARTNER instead would make the two negative cases prove nothing, because
        // fitsBoundedLevel copies the record to TRUSTED_PARTNER before it checks the ceiling.
        assertTrue(
            DesktopLinkTrust.fitsBoundedLevel(
                record(TransportTrustLevel.FIRST_PARTY, outbound = setOf("desktop.read_file"))
            )
        )
        assertTrue(
            DesktopLinkTrust.fitsBoundedLevel(
                record(TransportTrustLevel.FIRST_PARTY, outbound = emptySet())
            )
        )
        assertFalse(
            DesktopLinkTrust.fitsBoundedLevel(
                record(
                    TransportTrustLevel.FIRST_PARTY,
                    outbound = setOf("desktop.read_file", "terminal.exec")
                )
            )
        )
        assertFalse(
            DesktopLinkTrust.fitsBoundedLevel(
                record(TransportTrustLevel.FIRST_PARTY, inbound = setOf("ide.read_file"))
            )
        )
    }

    @Test
    fun `narrowing keeps every other field`() {
        val original = record(TransportTrustLevel.FIRST_PARTY)
        val narrowed = DesktopLinkTrust.bounded(original)

        assertEquals(TransportTrustLevel.TRUSTED_PARTNER, narrowed.trustLevel)
        assertEquals(original.peerId, narrowed.peerId)
        assertEquals(original.publicKeySha256, narrowed.publicKeySha256)
        assertEquals(original.outboundCapabilities, narrowed.outboundCapabilities)
        assertEquals(original.expiresAtEpochMs, narrowed.expiresAtEpochMs)
    }

    private fun record(
        level: TransportTrustLevel,
        signers: Set<String> = emptySet(),
        outbound: Set<String> = setOf("desktop.read_file"),
        inbound: Set<String> = emptySet()
    ) = PeerTrustRecord(
        peerId = "desktop-1",
        publicKeySha256 = "ab".repeat(32),
        trustLevel = level,
        inboundCapabilities = inbound,
        outboundCapabilities = outbound,
        expectedPlatformSignerSha256 = signers
    )
}
