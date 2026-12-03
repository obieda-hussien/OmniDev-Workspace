package com.omnidev.workspace.domain.engine

import android.app.ActivityManager
import android.content.Context

/** Persisted user pin plus an Android-owned, on-demand memory signal; no model input. */
internal object TeamPerformanceSettings {
    private const val PREFERENCES = "omni_team_performance_v1"
    private const val SERIAL = "force_serial_team_workers"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun forceSerial(context: Context): Boolean = prefs(context).getBoolean(SERIAL, false)

    fun setForceSerial(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(SERIAL, enabled).apply()
    }

    private inline fun <T> androidValue(fallback: T, read: () -> T): T =
        try { read() } catch (_: RuntimeException) { fallback }

    fun nextBatchSize(context: Context?, remaining: Int): Int {
        val manual = context?.let { androidValue(false) { forceSerial(it) } } ?: false
        if (manual) return TeamWorkerAdmission.nextBatchSize(remaining, true, false, false, 0L)
        val manager = androidValue<ActivityManager?>(null) {
            context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }
        val lowRam = manager?.let { androidValue(false) { it.isLowRamDevice } } ?: false
        val memory = manager?.let { service ->
            androidValue<ActivityManager.MemoryInfo?>(null) { ActivityManager.MemoryInfo().also(service::getMemoryInfo) }
        }
        return TeamWorkerAdmission.nextBatchSize(remaining, false, lowRam,
            memory?.lowMemory == true, memory?.totalMem ?: 0L)
    }
}
