package com.omnidev.workspace.data.admin

import android.content.Context

/**
 * The highest capability rung the device actually grants. It is probed at runtime, never assumed:
 * device owner is only set through provisioning, and a device admin is not a device owner.
 */
enum class CapabilityRung {
    /** Provisioned owner: owner-only policy calls are allowed on this rung. */
    DEVICE_OWNER,

    /** Active device admin only: owner-only calls throw on API 29+, so they are never attempted. */
    DEVICE_ADMIN,

    /** Neither: the app can only do what any app can do. */
    APP_ONLY,
}

/** What the probed rung is allowed to do, carried with the run so a dead run leaves the evidence. */
data class CapabilityLease(val rung: CapabilityRung) {
    val allowsOwnerPolicy: Boolean get() = rung == CapabilityRung.DEVICE_OWNER
    val allowsAdminPolicy: Boolean get() = rung != CapabilityRung.APP_ONLY

    /** Short, stable label for logs and run records. */
    val label: String
        get() = when (rung) {
            CapabilityRung.DEVICE_OWNER -> "device_owner"
            CapabilityRung.DEVICE_ADMIN -> "device_admin"
            CapabilityRung.APP_ONLY -> "app_only"
        }

    companion object {
        fun fromLabel(label: String?): CapabilityLease? = when (label?.trim()?.lowercase()) {
            "device_owner" -> CapabilityLease(CapabilityRung.DEVICE_OWNER)
            "device_admin" -> CapabilityLease(CapabilityRung.DEVICE_ADMIN)
            "app_only" -> CapabilityLease(CapabilityRung.APP_ONLY)
            else -> null
        }
    }
}

object DeviceCapabilityLadder {

    /** Highest rung the device grants, from the two probes that decide it. */
    fun rungFor(isDeviceOwner: Boolean, isAdminActive: Boolean): CapabilityRung = when {
        isDeviceOwner -> CapabilityRung.DEVICE_OWNER
        isAdminActive -> CapabilityRung.DEVICE_ADMIN
        else -> CapabilityRung.APP_ONLY
    }

    fun probe(context: Context): CapabilityLease = CapabilityLease(
        rungFor(
            isDeviceOwner = OmniDeviceAdminReceiver.isDeviceOwner(context),
            isAdminActive = OmniDeviceAdminReceiver.isAdminActive(context)
        )
    )
}
