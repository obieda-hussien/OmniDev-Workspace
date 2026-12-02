package com.omnidev.workspace.ui.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.omnidev.workspace.data.vault.VaultAccessPolicy
import java.util.WeakHashMap

/**
 * Explicit, foreground-only integration for cooperating HTTPS sites.
 * Does not emulate the Web Push or Notifications standards.
 */
internal object BrowserSiteNotifications {
    private const val BRIDGE = "OmniSiteNotifications"
    private const val CHANNEL = "omni_site_activity"
    private data class Consent(val origin: String, var lastPosted: Long = -1)
    private val consents = WeakHashMap<WebView, Consent>()

    fun isEnabled(view: WebView?, url: String): Boolean =
        view != null && consents[view]?.origin == VaultAccessPolicy.canonicalOrigin(url) && consents.containsKey(view)

    fun disable(view: WebView) {
        consents.remove(view)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            runCatching { WebViewCompat.removeWebMessageListener(view, BRIDGE) }
        }
    }

    fun enableFromUser(view: WebView, visibleUrl: String, privateTab: Boolean): Boolean {
        val origin = VaultAccessPolicy.canonicalOrigin(visibleUrl) ?: return false
        if (privateTab || view.url != visibleUrl || !view.isAttachedToWindow ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return false
        disable(view)
        val consent = Consent(origin)
        return runCatching {
            WebViewCompat.addWebMessageListener(view, BRIDGE, setOf(origin)) { source, message, sourceOrigin, isMainFrame, _ ->
                val now = SystemClock.elapsedRealtime()
                if (consents[source] !== consent || !BrowserSiteNotificationPolicy.allowed(
                        origin, source.url.orEmpty(), sourceOrigin.toString(),
                        isMainFrame, source.isAttachedToWindow && source.isShown && source.hasWindowFocus(),
                        com.omnidev.workspace.data.admin.CredentialInputGate.entering,
                        runCatching { message.data }.getOrNull(), now, consent.lastPosted
                    )) return@addWebMessageListener
                if (post(source.context.applicationContext)) consent.lastPosted = now
            }
            consents[view] = consent
            true
        }.getOrElse { false }
    }

    private fun post(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        return runCatching {
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Website activity", NotificationManager.IMPORTANCE_DEFAULT))
                if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
                Notification.Builder(context, CHANNEL)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }
            // No site-provided text, links, credentials, or URL in the notification.
            manager.notify(0x4F54, builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Omni browser")
                .setContentText("An approved website has an update. Open Omni to review it.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build())
            true
        }.getOrElse { false }
    }
}

internal object BrowserSiteNotificationPolicy {
    fun allowed(origin: String, currentUrl: String, sourceOrigin: String, mainFrame: Boolean,
                visible: Boolean, sensitive: Boolean, message: String?, now: Long, lastPosted: Long): Boolean =
        mainFrame && visible && !sensitive && message == "notify" &&
            VaultAccessPolicy.canonicalOrigin(origin) == origin &&
            VaultAccessPolicy.canonicalOrigin(currentUrl) == origin &&
            VaultAccessPolicy.canonicalOrigin(sourceOrigin) == origin &&
            now >= 0 && (lastPosted < 0 || (now >= lastPosted && now - lastPosted >= 60_000))
}
