package com.omnidev.workspace.data.autopilot

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.omnidev.workspace.R
import com.omnidev.workspace.data.tools.AgentNotificationService
import com.omnidev.workspace.domain.autopilot.NotificationWatchPolicy
import com.omnidev.workspace.domain.autopilot.NotificationWatchRule
import com.omnidev.workspace.domain.autopilot.WhatsAppReplyPreview
import com.omnidev.workspace.domain.autopilot.WhatsAppWatchCommand
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class AutopilotCandidate(
    val packageName: String,
    val conversationKey: String,
    val label: String,
    val observedAtMs: Long = 0,
    val directReplyOffered: Boolean? = null,
)

internal data class AutopilotStatus(
    val connected: Boolean = false,
    val discovering: Boolean = false,
    val discoveryScope: WhatsAppWatchCommand? = null,
    val candidates: List<AutopilotCandidate> = emptyList(),
    val rule: NotificationWatchRule? = null,
    val error: String? = null,
)

/**
 * Local, notify-only pilot. The listener never forwards message text to the scheduler or a model.
 * Android callback objects stay on the callback thread; only a minimal identity/timestamp crosses to IO.
 */
internal object NotificationAutopilot {
    private const val FILE_NAME = "omni-notification-autopilot-v1.json"
    private const val CHANNEL_ID = "omni_autopilot_wake"
    private const val WAKE_NOTIFICATION_ID = 0x4f41
    private const val CANDIDATE_LIMIT = 8
    private const val MAX_EVENT_AGE_MS = 120_000L
    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val mutable = MutableStateFlow(AutopilotStatus())
    private val change = AtomicLong()
    private val discoveryChange = AtomicLong()
    private val listener = AtomicReference<Any?>()
    private val stopped = AtomicBoolean(false)
    @Volatile private var storageLoaded = false
    private var loadFailed = false
    private var stored: NotificationWatchRule? = null
    val state: StateFlow<AutopilotStatus> = mutable.asStateFlow()

    @Suppress("DEPRECATION")
    fun supported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val component = ComponentName(context, AgentNotificationService::class.java)
        return try {
            val service = context.packageManager.getServiceInfo(component, 0)
            service.enabled && service.applicationInfo.enabled &&
                service.permission == Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun load(context: Context) {
        if (!available(context)) return
        val app = context.applicationContext
        io.launch { ensureLoaded(app) }
    }

    fun setDiscovery(enabled: Boolean, scope: WhatsAppWatchCommand? = null) {
        discoveryChange.incrementAndGet()
        mutable.update {
            val discovering = enabled && it.connected
            it.copy(discovering = discovering, discoveryScope = scope.takeIf { discovering }, candidates = emptyList())
        }
    }

    fun selectable(candidate: AutopilotCandidate, status: AutopilotStatus): Boolean {
        if (candidate !in status.candidates) return false
        val scope = status.discoveryScope
        return if (scope != null) {
            scope.acceptsCandidate(candidate.packageName, candidate.label) && status.candidates.size == 1
        } else {
            status.candidates.count { it.packageName == candidate.packageName && it.label == candidate.label } == 1
        }
    }

    fun start(context: Context, candidate: AutopilotCandidate) {
        if (!available(context) || !canStart(candidate, mutable.value)) return
        if (!fresh(candidate.observedAtMs, System.currentTimeMillis())) {
            mutable.update { it.copy(error = "This conversation preview expired. Wait for a fresh notification.") }
            return
        }
        val app = context.applicationContext
        val requested = change.incrementAndGet()
        val discoveryRequest = discoveryChange.get()
        val armedAt = System.currentTimeMillis()
        io.launch {
            if (change.get() != requested || listener.get() == null || !ensureLoaded(app) ||
                discoveryChange.get() != discoveryRequest || !canStart(candidate, mutable.value) ||
                !fresh(candidate.observedAtMs, System.currentTimeMillis())) return@launch
            val rule = NotificationWatchRule(candidate.packageName, candidate.conversationKey, armedAt)
            try {
                persist(app, rule)
                stored = rule
                if (change.get() == requested) stopped.set(false)
                mutable.update { it.copy(rule = rule, discovering = false, discoveryScope = null, candidates = emptyList(), error = null) }
            } catch (_: Exception) {
                mutable.update { it.copy(error = "Could not save the watch. No new watch was started.") }
            }
        }
    }

    private fun canStart(candidate: AutopilotCandidate, status: AutopilotStatus): Boolean =
        status.connected && status.discovering && status.rule == null && selectable(candidate, status)

    fun stop(context: Context) {
        if (!available(context)) return
        val app = context.applicationContext
        stopped.set(true)
        change.incrementAndGet()
        setDiscovery(false)
        io.launch {
            // Disarm in this process even if storage fails. A failed stop must not be reported as durable.
            stored = null
            storageLoaded = true
            loadFailed = false
            try {
                persist(app, null)
                mutable.update { it.copy(rule = null, error = null) }
            } catch (_: Exception) {
                mutable.update { it.copy(rule = null, error = "Stopped here, but stopping could not be saved. Try again before restarting Omni.") }
            }
            app.getSystemService(NotificationManager::class.java)?.cancel(WAKE_NOTIFICATION_ID)
        }
    }

    fun listenerConnected(context: Context, token: Any) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        listener.set(token)
        mutable.update { it.copy(connected = true) }
        load(context)
    }

    fun listenerDisconnected(token: Any) {
        if (listener.compareAndSet(token, null)) {
            discoveryChange.incrementAndGet()
            mutable.update { it.copy(connected = false, discovering = false, discoveryScope = null, candidates = emptyList()) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun posted(
        context: Context,
        token: Any,
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
    ) {
        if (listener.get() !== token || !available(context) || sbn.user != Process.myUserHandle() ||
            !NotificationWatchPolicy.acceptsCandidate(sbn.packageName, sbn.notification.shortcutId, true)) return
        val discovery = discoveryChange.get()
        val snapshot = mutable.value
        if (!snapshot.connected || (!snapshot.discovering &&
            (stopped.get() || (storageLoaded && snapshot.rule?.packageName != sbn.packageName)))) return
        val now = System.currentTimeMillis()
        if (!fresh(sbn.postTime, now)) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ranking = NotificationListenerService.Ranking()
        if (rankingMap?.getRanking(sbn.key, ranking) != true || !ranking.isConversation) return
        val shortcut = ranking.conversationShortcutInfo ?: return
        if (shortcut.id != n.shortcutId || shortcut.`package` != sbn.packageName) return

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return
        if (style.isGroupConversation) return
        val incoming = style.messages.maxByOrNull { it.timestamp } ?: return
        val sender = incoming.person ?: return
        val user = style.user
        // Some providers include the local sender explicitly (rather than a null Person).
        if ((sender.key != null && sender.key == user.key) || (sender.uri != null && sender.uri == user.uri) ||
            sender.name.isNullOrBlank() || sender.name.toString() == user.name?.toString()) return
        if (!fresh(incoming.timestamp, now)) return

        val pkg = sbn.packageName
        val key = conversationKey(pkg, shortcut.id)
        val messageAt = incoming.timestamp
        val app = context.applicationContext
        val request = change.get()
        val candidate = if (snapshot.discovering) {
            val label = sender.name.toString().filterNot(Char::isISOControl).trim().take(72)
            if (label.isBlank() || snapshot.discoveryScope?.acceptsCandidate(pkg, label) == false) null
            else AutopilotCandidate(pkg, key, label, now, directReplyOffered = whatsappReplyPreview(sbn))
        } else null
        io.launch {
            if (listener.get() !== token || change.get() != request || !available(app) || !ensureLoaded(app)) return@launch
            if (candidate != null) mutable.update { status ->
                if (!status.discovering || discoveryChange.get() != discovery) status else status.copy(candidates =
                    (listOf(candidate) + status.candidates.filterNot { it.conversationKey == key }).take(CANDIDATE_LIMIT))
            }
            if (stopped.get()) return@launch
            val current = stored ?: return@launch
            val next = NotificationWatchPolicy.match(current, pkg, key, messageAt, System.currentTimeMillis()) ?: return@launch
            if (stopped.get() || change.get() != request || listener.get() !== token) return@launch
            try {
                persist(app, next)
                stored = next
                mutable.update { it.copy(rule = next, error = null) }
            } catch (_: Exception) {
                mutable.update { it.copy(error = "An event was not recorded. No reminder was sent.") }
                return@launch
            }
            if (!stopped.get() && change.get() == request && listener.get() === token) notifyOwner(app)
        }
    }

    /** Only observes action metadata; never retains or invokes the PendingIntent. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun whatsappReplyPreview(sbn: StatusBarNotification): Boolean? {
        if (!WhatsAppReplyPreview.isWhatsApp(sbn.packageName)) return null
        val actions = sbn.notification.actions.orEmpty()
            .filter { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY }
            .map { action ->
                val intent = action.actionIntent
                val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (action.isAuthenticationRequired || intent?.isImmutable == true)
                WhatsAppReplyPreview.Action(
                    creatorMatches = intent?.creatorPackage == sbn.packageName,
                    sameProfile = intent?.creatorUserHandle == sbn.user,
                    standardAction = !action.isContextual && !restricted,
                    freeFormFields = action.remoteInputs.orEmpty().count {
                        it.allowFreeFormInput && it.resultKey.isNotBlank()
                    },
                )
            }
        return WhatsAppReplyPreview.available(sbn.packageName, actions)
    }

    private fun fresh(at: Long, now: Long): Boolean = at > 0 && at <= now && now - at <= MAX_EVENT_AGE_MS

    private fun conversationKey(pkg: String, shortcut: String): String =
        MessageDigest.getInstance("SHA-256").digest("$pkg\u0000$shortcut".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun available(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !context.applicationContext.isDeviceProtectedStorage &&
            context.getSystemService(UserManager::class.java)?.isUserUnlocked == true

    private fun metadataFile(context: Context): AtomicFile {
        check(!context.isDeviceProtectedStorage) { "Autopilot needs credential-protected storage" }
        return AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
    }

    private fun ensureLoaded(context: Context): Boolean {
        if (storageLoaded) return !loadFailed
        try {
            val json = try {
                JSONObject(metadataFile(context).readFully().toString(StandardCharsets.UTF_8))
            } catch (_: FileNotFoundException) { null }
            stored = if (json == null || !json.getBoolean("active")) null else NotificationWatchRule(
                json.getString("package"),
                json.getString("key").also { require(it.matches(Regex("[0-9a-f]{64}"))) },
                json.getLong("startedAt").also { require(it > 0) },
                json.getLong("watermark").also { require(it >= 0) },
                json.getInt("matches").also { require(it >= 0) },
            )
            mutable.update { it.copy(rule = stored, error = null) }
        } catch (_: Exception) {
            loadFailed = true
            stored = null
            mutable.update { it.copy(rule = null, error = "Could not read the saved watch. Nothing will run until it is stopped or reset.") }
        }
        storageLoaded = true
        return !loadFailed
    }

    private fun persist(context: Context, rule: NotificationWatchRule?) {
        val file = metadataFile(context)
        val json = JSONObject().put("active", rule != null)
        if (rule != null) json.put("package", rule.packageName).put("key", rule.conversationKey)
            .put("startedAt", rule.startedAtMs).put("watermark", rule.lastMatchedAtMs).put("matches", rule.matchedCount)
        val expected = json.toString().toByteArray(StandardCharsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(expected)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        // AtomicFile.finishWrite may log a rename error without throwing.
        if (!file.readFully().contentEquals(expected)) throw IOException("Autopilot state not committed")
    }

    @Suppress("MissingPermission")
    private fun notifyOwner(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Autopilot", NotificationManager.IMPORTANCE_LOW))
            manager.notify(WAKE_NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Autopilot")
                .setContentText("A watched event was recorded. No reply was sent.")
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setAutoCancel(true)
                .build())
        } catch (_: SecurityException) {
            // The durable event counter remains authoritative if notification permission changes.
        }
    }
}
