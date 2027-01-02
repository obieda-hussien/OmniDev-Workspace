package com.omnidev.workspace.data.tools

import com.omnilink.transport.PeerTrustRecord
import com.omnilink.transport.TransportTrustLevel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Trust lifetime and level rules for the desktop link.
 *
 * A pin made before the bounded level existed is a FIRST_PARTY record with no signer pin: the top
 * level, bounded only by the capability list. Such a record is left exactly as it is until the peer
 * next completes a session, and then it is narrowed to the bounded level only when every capability
 * it was granted already fits that level. A peer that would lose a capability keeps its level and is
 * reported in `status` instead, so nothing narrows silently in either direction.
 */
internal object DesktopLinkTrust {
    const val EIGHT_HOURS = "8h"
    const val THIRTY_DAYS = "30d"
    const val NEVER = "never"

    val CHOICES = listOf(EIGHT_HOURS, THIRTY_DAYS, NEVER)

    private const val HOUR_MS = 60L * 60L * 1000L
    private const val THIRTY_DAYS_MS = 30L * 24L * HOUR_MS

    /** An absent choice is valid and means the default; anything unrecognized is refused. */
    fun isValidChoice(choice: String?): Boolean =
        choice.isNullOrBlank() || choice.trim().lowercase() in CHOICES

    /** Trust-until choice to an absolute expiry. Null means the pin does not expire. */
    fun expiryFor(choice: String?, nowMillis: Long): Long? = when (choice?.trim()?.lowercase()) {
        EIGHT_HOURS -> nowMillis + 8L * HOUR_MS
        NEVER -> null
        else -> nowMillis + THIRTY_DAYS_MS
    }

    fun describe(expiresAtEpochMs: Long?): String =
        if (expiresAtEpochMs == null) {
            "no expiry until the user removes the desktop"
        } else {
            SimpleDateFormat("yyyy-MM-dd HH:mm z", Locale.US).format(Date(expiresAtEpochMs))
        }

    /** A record written before the bounded level existed: the top level, with no signer pin. */
    fun isLegacyBarePin(record: PeerTrustRecord): Boolean =
        record.trustLevel == TransportTrustLevel.FIRST_PARTY &&
            record.expectedPlatformSignerSha256.isEmpty()

    /**
     * Whether every capability this peer was granted already fits the bounded level, so narrowing
     * it removes nothing the peer could use today.
     */
    fun fitsBoundedLevel(record: PeerTrustRecord): Boolean {
        val probe = record.copy(trustLevel = TransportTrustLevel.TRUSTED_PARTNER)
        return record.outboundCapabilities.all(probe::capabilityAllowedByCeiling) &&
            record.inboundCapabilities.all(probe::capabilityAllowedByCeiling)
    }

    fun bounded(record: PeerTrustRecord): PeerTrustRecord =
        record.copy(trustLevel = TransportTrustLevel.TRUSTED_PARTNER)
}
