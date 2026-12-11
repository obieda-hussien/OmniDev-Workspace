package com.omnidev.workspace.data.admin

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.AtomicFile
import com.omnidev.workspace.data.autopilot.AutopilotWakeRun
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** What happened to the display for one unattended run. Recorded with the run either way. */
internal sealed interface ScreenHold {
    /** The stay-awake-while-charging policy is held for this run, with the value it replaced. */
    data class Holding(val previousValue: Int, val untilMs: Long) : ScreenHold

    /** The display could not be held, and the reason is the whole truth about the run's screen. */
    data class NotAvailable(val reason: String) : ScreenHold
}

/** A hold that outlives the process that took it, so a run that dies can still give the display back. */
internal data class ScreenHoldRecord(
    val token: String,
    val previousValue: Int,
    val untilMs: Long,
    val processStartMs: Long,
)

/**
 * Holds the display for one unattended run and gives it back when the run ends.
 *
 * Only the device-owner rung can do this: the policy is written with setGlobalSetting, which throws
 * for a plain admin on API 29+. On the lower rungs the run has no screen at all, and says so
 * instead of pretending. The hold is taken only while the device is charging, lasts at most
 * [UnattendedScreenBudget.MAX_SCREEN_ON_MS], belongs to the run token that took it, and is restored
 * by whichever comes first: the run finishing, the deadline, or the next process finding a hold
 * whose owner is gone.
 */
internal class UnattendedScreenControl(
    private val lease: CapabilityLease,
    private val isCharging: () -> Boolean,
    private val readStayAwake: () -> Int,
    private val writeStayAwake: (Int) -> Boolean,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val processStartedAtMs: () -> Long = { 0L },
    private val loadHeld: () -> ScreenHoldRecord? = { null },
    private val saveHeld: (ScreenHoldRecord?) -> Unit = {},
    private val scheduleRestore: (delayMs: Long, restore: () -> Unit) -> Unit = { _, _ -> },
) {
    companion object {
        /** AC, USB and wireless: the value the platform uses for "stay awake while plugged in". */
        const val STAY_AWAKE_CHARGING = 7
        const val REASON_NOT_OWNER = "not_device_owner"
        const val REASON_NOT_CHARGING = "not_charging"
        const val REASON_REJECTED = "policy_write_rejected"
        const val REASON_HELD_BY_ANOTHER_RUN = "held_by_another_run"
    }

    private var held: ScreenHoldRecord? = null
    private var budget: UnattendedScreenBudget? = null

    fun begin(token: String): ScreenHold {
        if (!lease.allowsOwnerPolicy) return ScreenHold.NotAvailable(REASON_NOT_OWNER)
        if (!isCharging()) return ScreenHold.NotAvailable(REASON_NOT_CHARGING)
        val now = nowMs()
        val existing = live(now)
        if (existing != null && existing.token != token) {
            return ScreenHold.NotAvailable(REASON_HELD_BY_ANOTHER_RUN)
        }
        val previous = existing?.previousValue ?: runCatching { readStayAwake() }.getOrDefault(0)
        if (!writeStayAwake(STAY_AWAKE_CHARGING)) return ScreenHold.NotAvailable(REASON_REJECTED)
        val runBudget = UnattendedScreenBudget().also { it.start(now) }
        val record = ScreenHoldRecord(
            token = token,
            previousValue = previous,
            untilMs = now + runBudget.remainingMs(now),
            processStartMs = processStartedAtMs(),
        )
        budget = runBudget
        held = record
        runCatching { saveHeld(record) }
        scheduleRestore(record.untilMs - now) { expire(token) }
        return ScreenHold.Holding(previous, record.untilMs)
    }

    /** Gives the display back for [token] only. Another run's hold is left untouched. */
    fun end(token: String): Boolean {
        val record = live(nowMs()) ?: return false
        if (record.token != token) return false
        return restore(record)
    }

    /**
     * Restores a hold left behind by an earlier process, or one whose deadline passed while the app
     * was not running. A hold that is still live in this process is adopted, so its run can end it.
     */
    fun recoverStaleHold() {
        val record = loadHeld() ?: return
        val now = nowMs()
        if (now < record.untilMs && record.processStartMs == processStartedAtMs()) {
            held = record
            scheduleRestore(record.untilMs - now) { expire(record.token) }
            return
        }
        restore(record)
    }

    private fun expire(token: String) {
        val record = live(nowMs()) ?: return
        if (record.token != token) return
        restore(record)
    }

    /** The hold in force right now, restoring it first if its deadline has already passed. */
    private fun live(now: Long): ScreenHoldRecord? {
        val record = held ?: loadHeld() ?: return null
        held = record
        if (now < record.untilMs) return record
        restore(record)
        return null
    }

    private fun restore(record: ScreenHoldRecord): Boolean {
        if (!writeStayAwake(record.previousValue)) return false
        held = null
        budget?.release()
        budget = null
        runCatching { saveHeld(null) }
        return true
    }
}

private const val SCREEN_HOLD_FILE_NAME = "omni-screen-hold-v1.json"

private object SharedHold {
    var instance: UnattendedScreenControl? = null
}

/**
 * One hold per process, so the run that starts it and the run that finishes it act on the same
 * lease, and so the deadline timer has a single owner. The value being held is also written to
 * disk: if the process dies mid-run the next start restores it instead of leaving the screen on.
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
    val file = AtomicFile(File(app.noBackupFilesDir, SCREEN_HOLD_FILE_NAME))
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
        },
        processStartedAtMs = { AutopilotWakeRun.processStartedAtMs() },
        loadHeld = { readScreenHold(file) },
        saveHeld = { record -> writeScreenHold(file, record) },
        scheduleRestore = { delayMs, restore ->
            Handler(Looper.getMainLooper()).postDelayed(restore, delayMs.coerceAtLeast(0L))
        },
    ).also {
        SharedHold.instance = it
        it.recoverStaleHold()
    }
}

private fun readScreenHold(file: AtomicFile): ScreenHoldRecord? = try {
    val json = JSONObject(file.readFully().toString(Charsets.UTF_8))
    ScreenHoldRecord(
        token = json.getString("token"),
        previousValue = json.getInt("previousValue"),
        untilMs = json.getLong("untilMs"),
        processStartMs = json.getLong("processStartMs"),
    )
} catch (_: FileNotFoundException) {
    null
} catch (_: Exception) {
    null
}

private fun writeScreenHold(file: AtomicFile, record: ScreenHoldRecord?) {
    if (record == null) {
        file.delete()
        return
    }
    val payload = JSONObject()
        .put("token", record.token)
        .put("previousValue", record.previousValue)
        .put("untilMs", record.untilMs)
        .put("processStartMs", record.processStartMs)
        .toString()
    val stream = file.startWrite()
    try {
        stream.write(payload.toByteArray(Charsets.UTF_8))
        stream.fd.sync()
        file.finishWrite(stream)
    } catch (failure: Exception) {
        file.failWrite(stream)
        throw failure
    }
}
