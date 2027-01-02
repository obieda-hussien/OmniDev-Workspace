package com.omnidev.workspace.data.tools

import com.omnilink.transport.PeerTrustRecord
import org.json.JSONArray
import org.json.JSONObject

/**
 * Response shape for `desktop_link` action `status`.
 *
 * A full transport fingerprint is the exact value a pairing dialog asks the user to compare, so
 * repeating it in a model-facing response hands the model the material it would need to talk a user
 * into pinning the wrong key. The default response therefore carries only a prefix, and the full
 * value needs an explicit `include_fingerprints` request that goes through the approval gate.
 */
internal object DesktopLinkStatus {
    const val SHORT_FINGERPRINT_CHARS = 8
    private const val FULL_FINGERPRINT_CHARS = 64

    /** Parses the `include_fingerprints` argument. Absent or unrecognized means no. */
    fun wantsFullFingerprints(args: Map<String, String>): Boolean =
        args["include_fingerprints"]?.trim()?.lowercase() in setOf("true", "1", "yes")

    fun shortFingerprint(fingerprint: String): String = fingerprint.take(SHORT_FINGERPRINT_CHARS)

    fun peer(
        record: PeerTrustRecord,
        endpoint: String?,
        includeFingerprints: Boolean,
        identityKind: String,
        hardwareKeyAvailable: Boolean
    ): JSONObject {
        val peer = JSONObject()
            .put("peer_id", record.peerId)
            .put("fingerprint_prefix", shortFingerprint(record.publicKeySha256))
            .put("granted_capabilities", JSONArray(record.outboundCapabilities.sorted()))
            .put("expired", record.isExpired())
            .put("trust_level", record.trustLevel.name)
            .put("trust_until_epoch_ms", record.expiresAtEpochMs ?: JSONObject.NULL)
            .put("legacy_bare_pin", DesktopLinkTrust.isLegacyBarePin(record))
            .put("bounded_level_fits", DesktopLinkTrust.fitsBoundedLevel(record))
            .put("identity", identityKind)
            .put("hardware_key_available", hardwareKeyAvailable)
            .put(
                "migration_pending",
                DesktopLinkIdentity.migrationPending(identityKind, hardwareKeyAvailable)
            )
            .put("endpoint", endpoint ?: JSONObject.NULL)
        if (includeFingerprints && record.publicKeySha256.length == FULL_FINGERPRINT_CHARS) {
            peer.put("public_key_sha256", record.publicKeySha256)
        }
        return peer
    }

    fun response(
        localPeerId: String,
        localFingerprint: String,
        peers: List<JSONObject>,
        includeFingerprints: Boolean
    ): JSONObject {
        val body = JSONObject()
            .put("local_peer_id", localPeerId)
            .put("local_fingerprint_prefix", shortFingerprint(localFingerprint))
            .put("paired_count", peers.size)
            .put("peers", JSONArray(peers))
        if (includeFingerprints && localFingerprint.length == FULL_FINGERPRINT_CHARS) {
            body.put("local_public_key_sha256", localFingerprint)
        }
        return body
    }
}
