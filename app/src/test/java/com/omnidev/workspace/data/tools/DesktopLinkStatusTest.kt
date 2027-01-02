package com.omnidev.workspace.data.tools

import com.omnilink.transport.PeerTrustRecord
import com.omnilink.transport.TransportTrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLinkStatusTest {

    private val peerFingerprint = "ab".repeat(32)
    private val localFingerprint = "cd".repeat(32)

    @Test
    fun `the default response carries no full fingerprint`() {
        val body = DesktopLinkStatus.response(
            localPeerId = "phone-1",
            localFingerprint = localFingerprint,
            peers = listOf(
                DesktopLinkStatus.peer(
                    record(),
                    "192.168.1.5:49371",
                    includeFingerprints = false,
                    identityKind = DesktopLinkIdentity.KIND_SOFTWARE,
                    hardwareKeyAvailable = true
                )
            ),
            includeFingerprints = false
        )

        assertEquals("phone-1", body.getString("local_peer_id"))
        assertEquals(8, body.getJSONArray("peers").getJSONObject(0).getString("fingerprint_prefix").length)
        assertFalse(containsFullFingerprint(body.toString()))
        val peer = body.getJSONArray("peers").getJSONObject(0)
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, peer.getString("identity"))
        assertTrue(peer.getBoolean("migration_pending"))
        assertTrue(peer.getBoolean("hardware_key_available"))
    }

    @Test
    fun `full fingerprints appear only when they are requested`() {
        val body = DesktopLinkStatus.response(
            localPeerId = "phone-1",
            localFingerprint = localFingerprint,
            peers = listOf(
                DesktopLinkStatus.peer(
                    record(),
                    null,
                    includeFingerprints = true,
                    identityKind = DesktopLinkIdentity.KIND_HARDWARE,
                    hardwareKeyAvailable = true
                )
            ),
            includeFingerprints = true
        )

        assertEquals(
            peerFingerprint,
            body.getJSONArray("peers").getJSONObject(0).getString("public_key_sha256")
        )
        assertEquals(localFingerprint, body.getString("local_public_key_sha256"))
    }

    @Test
    fun `include_fingerprints is true only when it is asked for`() {
        assertTrue(DesktopLinkStatus.wantsFullFingerprints(mapOf("include_fingerprints" to "true")))
        assertTrue(DesktopLinkStatus.wantsFullFingerprints(mapOf("include_fingerprints" to " YES ")))
        assertFalse(DesktopLinkStatus.wantsFullFingerprints(emptyMap()))
        assertFalse(DesktopLinkStatus.wantsFullFingerprints(mapOf("include_fingerprints" to "maybe")))
    }

    private fun record() = PeerTrustRecord(
        peerId = "desktop-1",
        publicKeySha256 = peerFingerprint,
        trustLevel = TransportTrustLevel.FIRST_PARTY,
        inboundCapabilities = emptySet(),
        outboundCapabilities = setOf("desktop.read_file")
    )

    private fun containsFullFingerprint(json: String): Boolean =
        Regex("[0-9a-f]{64}").containsMatchIn(json)
}
