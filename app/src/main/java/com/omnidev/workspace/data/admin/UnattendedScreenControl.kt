package com.omnidev.workspace.data.admin

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.Settings

/** What happened to the display for one unattended run. Recorded with the run either way. */
internal sealed interface ScreenHold {
    /** The stay-awake-while-charging policy is held for this run, with the value it replaced. */
    data class Holding(val previousValue: Int, val untilMs: Long) : ScreenHold

    /** The display could not be held, and the reason is the whole truth about the run's screen. */
    data class NotAvailable(val reason: String) : ScreenHold
}

/**
 * Holds the display for one unattended run and gives it back when the run ends.
 *
 * Only the device-owner rung can do this: the policy is written with setGlobalSetting, which throws
 * for a plain admin on API 29+. On the lower rungs the run has no screen at all, and says so
 * instead of pretending. The hold is taken only while the device is charging, lasts at most
 * [UnattendedScreenBudget.MAX_SCREEN_ON_MS], and restores the previous value on release.
 */
internal class UnattendedScreenControl(
    private val lease: CapabilityLease,
    private val isCharging: () -> Boolean,
    private val readStayAwake: () -> Int,
    private val writeStayAwake: (Int) -> Boolean,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    companion object {
        /** AC, USB and wireless: the value the platform uses for "stay awake while plugged in". */
        const val STAY_AWAKE_CHARGING = 7
        const val REASON_NOT_OWNER = "not_device_owner"
        const val REASON_NOT_CHARGING = "not_charging"
        const val REASON_REJECTED = "policy_write_rejected"
    }

    private val budget = UnattendedScreenBudget()
    private var previousValue: Int? = null

    fun begin(): ScreenHold {
        if (!lease.allowsOwnerPolicy) return ScreenHold.NotAvailable(REASON_NOT_OWNER)
        if (!isCharging()) return ScreenHold.NotAvailable(REASON_NOT_CHARGING)
        val previous = runCatching { readStayAwake() }.getOrDefault(0)
        if (!writeStayAwake(STAY_AWAKE_CHARGING)) return ScreenHold.NotAvailable(REASON_REJECTED)
        previousValue = previous
        val now = nowMs()
        budget.start(now)
        return ScreenHold.Holding(previous, now + budget.remainingMs(now))
    }

    /** Gives the display back. Returns false when there was nothing held, or the restore failed. */
    fun end(): Boolean {
        val previous = previousValue ?: return false
        previousValue = null
        budget.release()
        return writeStayAwake(previous)
    }
}

private object SharedHold {
    var instance: UnattendedScreenControl? = null
}

/**
 * One hold per process, so the run that starts it and the run that finishes it act on the same
 * lease. If the process dies while holding, the value it replaced is kept in the run record.
 */
@Synchronized
internal fun unattendedScreenControl(
    context: Context,
    lease: CapabilityLease = DeviceCapabilityLadder.probe(context),
): UnattendedScreenControl {
    SharedHold.instance?.let { return it }
    val app = context.applicationContext
    val dpm = app.getSystemService(android.app.admin.DevicePolicyManager::class.java)
    val admin = OmniDeviceAdminReceiver.getComponentName(app)
    return UnattendedScreenControl(
        lease = lease,
        isCharging = {
            runCatching {
                val status = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            }.getOrDefault(false)
        },
        readStayAwake = {
            runCatching {
                Settings.Global.getInt(app.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0)
            }.getOrDefault(0)
        },
        writeStayAwake = { value ->
            runCatching {
                requireNotNull(dpm).setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, value.toString())
                true
            }.getOrDefault(false)
        }
    ).also { SharedHold.instance = it }
}
