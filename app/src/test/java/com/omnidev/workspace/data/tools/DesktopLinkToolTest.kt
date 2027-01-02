package com.omnidev.workspace.data.tools

import com.omnilink.transport.InMemoryPeerTrustStore
import com.omnilink.transport.OmniMultiplexedConnection
import com.omnilink.transport.OmniTcpServer
import com.omnilink.transport.PeerAdmissionHandler
import com.omnilink.transport.JvmEcSigningIdentity
import com.omnilink.transport.PeerRole
import com.omnilink.transport.PeerTrustRecord
import com.omnilink.transport.PeerTrustProfiles
import com.omnilink.transport.PeerTrustStore
import com.omnilink.transport.SigningIdentity
import com.omnilink.transport.TransportTrustLevel
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.OmniAuditLog
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * The refusal paths of `desktop_link`, driven through [DesktopLinkTool.dispatch] with a fake store
 * and a fake gate. Every case here has to end without touching the network: a denied action must
 * stop before any connection is opened, and a denied pairing must leave the trust store empty.
 */
class DesktopLinkToolTest {

    private val peerFingerprint = "ab".repeat(32)
    private val identity = JvmEcSigningIdentity.generate("omni-android-test", PeerRole.ANDROID)

    private class FakeStore(private val identity: JvmEcSigningIdentity) : DesktopLinkStore {
        override fun identity(): JvmEcSigningIdentity = identity
        // The JVM has no AndroidKeyStore, so these tests exercise the software path. The hardware
        // path is verified on a device, and the marker logic is the same for both.
        override fun hardwareIdentity(peerId: String): SigningIdentity = identity
        override fun hardwareIdentityAvailable(): Boolean = false
        override fun identityKind(peerId: String): String? = kinds[peerId]
        override fun setIdentityKind(peerId: String, kind: String) { kinds[peerId] = kind }
        private val kinds = mutableMapOf<String, String>()
        override val trust: PeerTrustStore = InMemoryPeerTrustStore()
        private val endpoints = mutableMapOf<String, Pair<String, Int>>()

        override fun endpoint(peerId: String): Pair<String, Int>? = endpoints[peerId]

        override fun saveEndpoint(peerId: String, host: String, port: Int) {
            endpoints[peerId] = host to port
        }

        override fun forgetEndpoint(peerId: String) {
            endpoints.remove(peerId)
        }
    }

    private fun store() = FakeStore(identity)

    private fun record() = PeerTrustRecord(
        peerId = "desktop-1",
        publicKeySha256 = peerFingerprint,
        trustLevel = TransportTrustLevel.FIRST_PARTY,
        inboundCapabilities = emptySet(),
        outboundCapabilities = setOf("desktop.read_file")
    )

    private fun errorCode(result: ToolExecutionResult): String =
        JSONObject(result.output).getString("error")

    @Test
    fun `status refuses full fingerprints when the user does not approve`() = runBlocking {
        val store = store().apply { trust.put(record()) }
        var gateCalls = 0
        val denying = ConfirmationGate { _, _, _ -> gateCalls++; false }

        val result = DesktopLinkTool.dispatch(
            store,
            "status",
            mapOf("include_fingerprints" to "true"),
            denying
        )

        assertEquals(1, gateCalls)
        assertTrue(result.isError)
        assertFalse(JSONObject(result.output).getBoolean("ok"))
        assertEquals("DENIED", errorCode(result))
        assertFalse(Regex("[0-9a-f]{64}").containsMatchIn(result.output))
    }

    @Test
    fun `status discloses full fingerprints after approval`() = runBlocking {
        val store = store().apply { trust.put(record()) }

        val result = DesktopLinkTool.dispatch(
            store,
            "status",
            mapOf("include_fingerprints" to "true"),
            ConfirmationGate { _, _, _ -> true }
        )

        assertTrue(JSONObject(result.output).getBoolean("ok"))
        assertTrue(result.output.contains(peerFingerprint))
        assertTrue(result.output.contains(identity.publicKeySha256()))
    }

    @Test
    fun `removing a peer keeps the pairing when the user does not approve`() = runBlocking {
        val store = store().apply { trust.put(record()) }

        val result = DesktopLinkTool.dispatch(
            store,
            "remove_peer",
            mapOf("peer_id" to "desktop-1"),
            ConfirmationGate { _, _, _ -> false }
        )

        assertEquals("DENIED", errorCode(result))
        assertNotNull(store.trust.get("desktop-1"))
    }

    @Test
    fun `pairing is refused and nothing is written when the user does not approve`() = runBlocking {
        val store = store()

        val result = DesktopLinkTool.dispatch(
            store,
            "trust_peer",
            mapOf(
                "host" to "192.168.1.5",
                "port" to "49371",
                "public_key_sha256" to peerFingerprint,
                "capabilities" to "desktop.read_file"
            ),
            ConfirmationGate { _, _, _ -> false }
        )

        assertEquals("DENIED", errorCode(result))
        assertTrue(store.trust.all().isEmpty())
    }

    @Test
    fun `a request is refused before connecting when the user does not approve`() = runBlocking {
        val store = store().apply {
            trust.put(record())
            saveEndpoint("desktop-1", "192.168.1.5", 49371)
        }

        val result = DesktopLinkTool.dispatch(
            store,
            "request",
            mapOf(
                "peer_id" to "desktop-1",
                "capability" to "desktop.read_file",
                "json_payload" to "{}"
            ),
            ConfirmationGate { _, _, _ -> false }
        )

        assertEquals("DENIED", errorCode(result))
    }

    @Test
    fun `a capability that was not granted is refused before the gate is asked`() = runBlocking {
        val store = store().apply {
            trust.put(record())
            saveEndpoint("desktop-1", "192.168.1.5", 49371)
        }
        var gateCalls = 0

        val result = DesktopLinkTool.dispatch(
            store,
            "request",
            mapOf(
                "peer_id" to "desktop-1",
                "capability" to "desktop.write_file",
                "json_payload" to "{}"
            ),
            ConfirmationGate { _, _, _ -> gateCalls++; true }
        )

        assertEquals("CAPABILITY_NOT_GRANTED", errorCode(result))
        assertEquals(0, gateCalls)
    }

    @Test
    fun `pairing writes a record with no inbound authority`() = runBlocking {
        val desktopIdentity = JvmEcSigningIdentity.generate("desktop-pair", PeerRole.DESKTOP)
        val server = OmniTcpServer(
            identity = desktopIdentity,
            trustStore = InMemoryPeerTrustStore(),
            admissionHandler = PeerAdmissionHandler { candidate ->
                PeerTrustProfiles.chatSandbox(candidate)
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            port = 0
        )
        server.start(onSession = { it.close() }, onError = {})
        val store = store()

        val result = DesktopLinkTool.dispatch(
            store,
            "trust_peer",
            mapOf(
                "host" to "127.0.0.1",
                "port" to server.localPort.toString(),
                "public_key_sha256" to desktopIdentity.publicKeySha256(),
                "capabilities" to "desktop.read_file",
                "trust_until" to "8h"
            ),
            ConfirmationGate { _, _, _ -> true }
        )

        val record = store.trust.get(desktopIdentity.peerId)
        assertTrue(result.output, JSONObject(result.output).getBoolean("ok"))
        assertNotNull(record)
        assertEquals(emptySet<String>(), record!!.inboundCapabilities)
        assertEquals(setOf("desktop.read_file"), record.outboundCapabilities)
        assertNotNull(record.expiresAtEpochMs)
        // The marker is written before the pairing is reported, so a peer never exists without one.
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, store.identityKind(desktopIdentity.peerId))

        server.close()
    }

    @Test
    fun `pinging twice inside the cooldown is refused and every ping is audited`() = runBlocking {
        val desktopIdentity = JvmEcSigningIdentity.generate("desktop-ping", PeerRole.DESKTOP)
        val server = OmniTcpServer(
            identity = desktopIdentity,
            trustStore = InMemoryPeerTrustStore(),
            admissionHandler = PeerAdmissionHandler { candidate ->
                PeerTrustProfiles.chatSandbox(candidate)
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            port = 0
        )
        server.start(
            onSession = { session -> OmniMultiplexedConnection(session).awaitClosed() },
            onError = {}
        )
        val store = store()
        store.trust.put(
            PeerTrustRecord(
                peerId = desktopIdentity.peerId,
                publicKeySha256 = desktopIdentity.publicKeySha256(),
                trustLevel = TransportTrustLevel.FIRST_PARTY,
                inboundCapabilities = setOf("desktop.*"),
                outboundCapabilities = setOf("desktop.*")
            )
        )
        store.saveEndpoint(desktopIdentity.peerId, "127.0.0.1", server.localPort)
        OmniAuditLog.clearForTest()

        val first = DesktopLinkTool.dispatch(store, "ping", mapOf("peer_id" to desktopIdentity.peerId))
        val second = DesktopLinkTool.dispatch(store, "ping", mapOf("peer_id" to desktopIdentity.peerId))

        assertTrue(first.output, JSONObject(first.output).getBoolean("ok"))
        assertEquals("PING_COOLDOWN", JSONObject(second.output).getString("error"))
        assertTrue(
            "the ping should leave an audit line",
            OmniAuditLog.snapshot().any { it.preview.contains(desktopIdentity.peerId) }
        )

        server.close()
    }
}
