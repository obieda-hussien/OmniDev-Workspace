package com.omnidev.workspace.data.tools

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock

/** Optional native agent-browser receipts, not a Web Push subscription. */
internal object BrowserAlerts {
    private const val CHANNEL = "omni_browser_activity"
    private const val PREFS = "omni_browser_alerts"
    private const val ENABLED = "enabled"
    private var lastPostedAt = -1L

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabledFromUser(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, enabled).apply()
    }

    fun available(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) &&
            (Build.VERSION.SDK_INT < 26 || manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
    }

    @Synchronized
    fun navigationResult(context: Context, privateTab: Boolean, failed: Boolean) {
        if (privateTab) return
        val now = SystemClock.elapsedRealtime()
        if (!BrowserAlertPolicy.shouldPost(privateTab, enabled(context), available(context), now, lastPostedAt)) return
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Omni browser activity", NotificationManager.IMPORTANCE_DEFAULT))
                Notification.Builder(context, CHANNEL)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }
            val message = if (failed) "A browser navigation needs attention." else "The browser completed a navigation."
            manager.notify(0x4F53, builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Omni browser")
                .setContentText(message)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build())
            lastPostedAt = now
        }
    }
}

internal object BrowserAlertPolicy {
    fun shouldPost(privateTab: Boolean, optedIn: Boolean, permitted: Boolean, now: Long, lastPosted: Long): Boolean =
        !privateTab && optedIn && permitted && now >= 0 &&
            (lastPosted < 0 || (now >= lastPosted && now - lastPosted >= 10_000L))
}
