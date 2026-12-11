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

/** What happened to the awake hold for one unattended run. Recorded with the run either way. */
internal sealed interface AwakeHold {
    /** The stay-awake-while-charging policy is held for this run, with the value it replaced. */
    data class Holding(val previousValue: Int, val untilMs: Long) : AwakeHold

    /** The device could not be kept awake, and the reason is the whole truth about the run's hold. */
    data class NotAvailable(val reason: String) : AwakeHold
}

/** A hold that outlives the process that took it, so a run that dies can still release it. */
internal data class AwakeHoldRecord(
    val token: String,
    val previousValue: Int,
    val untilMs: Long,
    val processStartMs: Long,
)

/**
 * Keeps the device from sleeping while charging for one unattended run, and lets go when it ends.
 *
 * This is the stay-awake-while-charging setting, nothing more: it does not wake a dark display, it
 * does not dismiss the keyguard, and it does not turn the screen off afterwards. A run needs no
 * visible window, so whether the hold is taken changes nothing about whether the run completes.
 *
 * Only the device-owner rung can take it: the policy is written with setGlobalSetting, which throws
 * for a plain admin on API 29+. On the lower rungs the run takes no hold at all and says so instead
 * of pretending. The hold is taken only while the device is charging, lasts at most
 * [UnattendedAwakeBudget.MAX_AWAKE_MS], belongs to the run token that took it, and is restored
 * by whichever comes first: the run finishing, the deadline, or the next process finding a hold
 * whose owner is gone.
 */
internal class UnattendedAwakeHold(
    private val lease: CapabilityLease,
    private val isCharging: () -> Boolean,
    private val readStayAwake: () -> Int,
    private val writeStayAwake: (Int) -> Boolean,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val processStartedAtMs: () -> Long = { 0L },
    private val loadHeld: () -> AwakeHoldRecord? = { null },
    private val saveHeld: (AwakeHoldRecord?) -> Unit = {},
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

    private var held: AwakeHoldRecord? = null
    private var budget: UnattendedAwakeBudget? = null

    fun begin(token: String): AwakeHold {
        if (!lease.allowsOwnerPolicy) return AwakeHold.NotAvailable(REASON_NOT_OWNER)
        if (!isCharging()) return AwakeHold.NotAvailable(REASON_NOT_CHARGING)
        val now = nowMs()
        val existing = live(now)
        if (existing != null && existing.token != token) {
            return AwakeHold.NotAvailable(REASON_HELD_BY_ANOTHER_RUN)
        }
        val previous = existing?.previousValue ?: runCatching { readStayAwake() }.getOrDefault(0)
        if (!writeStayAwake(STAY_AWAKE_CHARGING)) return AwakeHold.NotAvailable(REASON_REJECTED)
        val runBudget = UnattendedAwakeBudget().also { it.start(now) }
        val record = AwakeHoldRecord(
            token = token,
            previousValue = previous,
            untilMs = now + runBudget.remainingMs(now),
            processStartMs = processStartedAtMs(),
        )
        budget = runBudget
        held = record
        runCatching { saveHeld(record) }
        scheduleRestore(record.untilMs - now) { expire(token) }
        return AwakeHold.Holding(previous, record.untilMs)
    }

    /** Releases the hold for [token] only. Another run's hold is left untouched. */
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
    private fun live(now: Long): AwakeHoldRecord? {
        val record = held ?: loadHeld() ?: return null
        held = record
        if (now < record.untilMs) return record
        restore(record)
        return null
    }

    private fun restore(record: AwakeHoldRecord): Boolean {
        if (!writeStayAwake(record.previousValue)) return false
        held = null
        budget?.release()
        budget = null
        runCatching { saveHeld(null) }
        return true
    }
}

private const val AWAKE_HOLD_FILE_NAME = "omni-awake-hold-v1.json"

/** The name the hold was written under before it was renamed, still read so an update cannot strand one. */
private const val LEGACY_HOLD_FILE_NAME = "omni-screen-hold-v1.json"

private object SharedHold {
    var instance: UnattendedAwakeHold? = null
}

/**
 * One hold per process, so the run that starts it and the run that finishes it act on the same
 * lease, and so the deadline timer has a single owner. The value being held is also written to
 * disk: if the process dies mid-run the next start restores it instead of leaving the device
 * kept awake.
 */
@Synchronized
internal fun unattendedAwakeHold(
    context: Context,
    lease: CapabilityLease = DeviceCapabilityLadder.probe(context),
): UnattendedAwakeHold {
    SharedHold.instance?.let { return it }
    val app = context.applicationContext
    val dpm = app.getSystemService(android.app.admin.DevicePolicyManager::class.java)
    val admin = OmniDeviceAdminReceiver.getComponentName(app)
    val file = AtomicFile(File(app.noBackupFilesDir, AWAKE_HOLD_FILE_NAME))
    val legacyFile = AtomicFile(File(app.noBackupFilesDir, LEGACY_HOLD_FILE_NAME))
    return UnattendedAwakeHold(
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
        loadHeld = {
            // A hold written before the rename is adopted, then moved to the current name, so an
            // update that killed the holding process still gives the device back.
            readAwakeHold(file) ?: readAwakeHold(legacyFile)?.also { record ->
                runCatching {
                    writeAwakeHold(file, record)
                    legacyFile.delete()
                }
            }
        },
        saveHeld = { record -> writeAwakeHold(file, record) },
        scheduleRestore = { delayMs, restore ->
            Handler(Looper.getMainLooper()).postDelayed(restore, delayMs.coerceAtLeast(0L))
        },
    ).also {
        SharedHold.instance = it
        it.recoverStaleHold()
    }
}

private fun readAwakeHold(file: AtomicFile): AwakeHoldRecord? = try {
    val json = JSONObject(file.readFully().toString(Charsets.UTF_8))
    AwakeHoldRecord(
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

private fun writeAwakeHold(file: AtomicFile, record: AwakeHoldRecord?) {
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
