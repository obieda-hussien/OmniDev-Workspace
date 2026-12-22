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
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.omnidev.workspace.R
import com.omnidev.workspace.data.tools.AgentNotificationService
import com.omnidev.workspace.domain.autopilot.NotificationLabelPolicy
import com.omnidev.workspace.domain.autopilot.NotificationWatchPolicy
import com.omnidev.workspace.domain.autopilot.NotificationWatchRule
import com.omnidev.workspace.domain.autopilot.WhatsAppReplyPreview
import com.omnidev.workspace.domain.autopilot.WhatsAppWatchCommand
import com.omnidev.workspace.data.background.BackgroundChatRuntime
import com.omnidev.workspace.data.background.BackgroundChatTaskStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * Local notification watch. The listener never forwards message text to the scheduler or a model.
 * Android callback objects stay on the callback thread; only a minimal identity/timestamp crosses to IO.
 */
internal object NotificationAutopilot {
    private const val FILE_NAME = "omni-notification-autopilot-v1.json"
    private const val CHANNEL_ID = "omni_autopilot_wake"
    private const val WAKE_NOTIFICATION_ID = 0x4f41
    private const val STOPPED_NOTIFICATION_ID = 0x4f43
    private const val CANDIDATE_LIMIT = 8
    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val mutable = MutableStateFlow(AutopilotStatus())
    private val change = AtomicLong()
    private val drainRecheck = AtomicLong()
    private val discoveryChange = AtomicLong()
    private val listener = AtomicReference<Any?>()
    private val service = AtomicReference<NotificationListenerService?>()
    private val stopped = AtomicBoolean(false)
    @Volatile private var storageLoaded = false

    /**
     * The acceptance window, in one place: the callback-side prefilter and the stored policy both
     * read this value, so the panel setting cannot disagree with itself. A dozing phone delivers
     * notifications minutes late, so the default is generous.
     */
    @Volatile private var eventWindowMs = NotificationWatchPolicy.DEFAULT_MAX_EVENT_AGE_MS
    private var loadFailed = false
    private val wakeLock = Mutex()

    private fun serializeWake(block: suspend () -> Unit) {
        io.launch { wakeLock.withLock { block() } }
    }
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
        serializeWake {
            if (!ensureLoaded(app) || stopped.get()) return@serializeWake
            runCatching { refreshEventWindow(AutopilotControl.state(app).value) }
            runCatching {
                resumePending(app, wakeStore(app), System.currentTimeMillis())
            }
        }
    }

    /** The panel writes the same value the prefilter reads, so a change applies at once. */
    fun setEventWindow(minutes: Int) {
        eventWindowMs = AutopilotControlState.clampWindowMinutes(minutes) * 60_000L
    }

    private fun refreshEventWindow(control: AutopilotControlState) {
        eventWindowMs = AutopilotControlState.clampWindowMinutes(control.eventWindowMinutes) * 60_000L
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
        serializeWake {
            if (change.get() != requested || listener.get() == null || !ensureLoaded(app) ||
                discoveryChange.get() != discoveryRequest || !canStart(candidate, mutable.value) ||
                !fresh(candidate.observedAtMs, System.currentTimeMillis())) return@serializeWake
            val rule = NotificationWatchRule(candidate.packageName, candidate.conversationKey, armedAt)
            try {
                val next = NotificationWakeState(rule)
                wakeStore(app).save(next)
                // The conversation he picked is the only thing that creates a reply grant.
                AutopilotConversations.grant(app, candidate.conversationKey, candidate.label)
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
        serializeWake {
            // Disarm in this process even if storage fails. A failed stop must not be reported as durable.
            storageLoaded = true
            loadFailed = false
            try {
                wakeStore(app).save(NotificationWakeState())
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
        service.set(context as? NotificationListenerService)
        mutable.update { it.copy(connected = true) }
        load(context)
    }

    fun listenerDisconnected(token: Any) {
        if (listener.compareAndSet(token, null)) {
            service.set(null)
            discoveryChange.incrementAndGet()
            mutable.update { it.copy(connected = false, discovering = false, discoveryScope = null, candidates = emptyList()) }
        }
    }

    internal fun listenerService(): NotificationListenerService? = service.get()

    internal fun isWatchingReply(recipient: WakeReplyRecipient): Boolean {
        if (stopped.get()) return false
        val snapshot = mutable.value
        val rule = snapshot.rule ?: return false
        return snapshot.connected && rule.packageName == recipient.packageName &&
            rule.conversationKey == recipient.conversationDigest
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
        val shortcutId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ranking = NotificationListenerService.Ranking()
            if (rankingMap?.getRanking(sbn.key, ranking) != true || !ranking.isConversation) return
            val shortcut = ranking.conversationShortcutInfo ?: return
            if (shortcut.id != n.shortcutId || shortcut.`package` != sbn.packageName) return
            shortcut.id
        } else {
            n.shortcutId?.takeIf { it.isNotBlank() } ?: return
        }

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return
        if (style.isGroupConversation) return
        val latest = style.messages.maxByOrNull { it.timestamp } ?: return
        val user = style.user
        fun isIncoming(sender: Person?): Boolean =
            sender != null && !sender.name.isNullOrBlank() && sender.name.toString() != user.name?.toString() &&
                (sender.key == null || sender.key != user.key) && (sender.uri == null || sender.uri != user.uri)

        val sender = latest.person ?: return
        // Preserve the self-message guard when providers repost a conversation after a reply.
        if (!isIncoming(sender) || !fresh(latest.timestamp, now)) return
        val pkg = sbn.packageName
        val key = conversationKey(pkg, shortcutId)
        // The owner asked to know who woke the run. A direct chat's conversation is the sender, so
        // the two labels agree here; both are sanitized identifiers, never message text.
        val conversationLabel = NotificationLabelPolicy.sanitize(latest.person?.name?.toString())
        val events = style.messages.asSequence()
            .filter { isIncoming(it.person) && fresh(it.timestamp, now) }
            .sortedBy { it.timestamp }
            .map {
                NotificationWakeEvent(
                    pkg,
                    key,
                    it.timestamp,
                    senderLabel = NotificationLabelPolicy.sanitize(it.person?.name?.toString()),
                    conversationLabel = conversationLabel,
                    lateByMs = NotificationWatchPolicy.latenessMs(it.timestamp, now),
                )
            }
            .toList()
        val app = context.applicationContext
        val request = change.get()
        val candidate = if (snapshot.discovering) {
            val label = NotificationLabelPolicy.sanitize(sender.name?.toString()).orEmpty()
            if (label.isBlank() || snapshot.discoveryScope?.acceptsCandidate(pkg, label) == false) null
            else AutopilotCandidate(pkg, key, label, now, directReplyOffered = whatsappReplyPreview(sbn))
        } else null
        serializeWake {
            if (listener.get() !== token || change.get() != request || !available(app) || !ensureLoaded(app)) return@serializeWake
            if (candidate != null) mutable.update { status ->
                if (!status.discovering || discoveryChange.get() != discovery) status else status.copy(candidates =
                    (listOf(candidate) + status.candidates.filterNot { it.conversationKey == key }).take(CANDIDATE_LIMIT))
            }
            if (stopped.get() || change.get() != request || listener.get() !== token) return@serializeWake
            val store = wakeStore(app)
            val control = AutopilotControl.state(app).value
            val nowMs = System.currentTimeMillis()
            refreshEventWindow(control)
            val plan = AutopilotWakeRun.plan(control, pkg, conversationLabel, nowMs)
            var matched: NotificationWakeState? = null
            try {
                for (event in events) {
                    val next = store.receive(
                        event,
                        now,
                        mayStart = plan is WakeRunPlan.Start,
                        maxEventAgeMs = eventWindowMs,
                    )
                    if (next != null) matched = next
                }
            } catch (_: Exception) {
                mutable.update { it.copy(error = "An event was not recorded. No reminder was sent.") }
                return@serializeWake
            }
            val next = matched ?: return@serializeWake
            mutable.update { it.copy(rule = next.rule, error = null) }
            // The book is how a name can later resolve to one conversation instead of a guess.
            AutopilotConversations.remember(app, key, conversationLabel)
            // Recording a wake is not news: the run's own outcome decides whether he hears about
            // it (see WakeNotificationPolicy), and the history keeps the rest.
            runCatching { resumePending(app, store, nowMs) }
        }
    }

    private suspend fun resumePending(context: Context, store: NotificationWakeStore, nowMs: Long) {
        val resume = store.resumePending(
            nowMs = nowMs,
            recoverIfLive = { token ->
                // A repair run is not a chat run, so it is asked first: while it is in progress the
                // owed wakes wait for it instead of starting a second run or being dropped.
                val repairDelay = AutopilotWakeRun.repairRecheckDelayMs(context, token, nowMs)
                if (repairDelay != null) {
                    repairDelay
                } else {
                    val run = AutopilotWakeRun.resolveActiveRun(
                        BackgroundChatTaskStore.get(context, token),
                        nowMs,
                        AutopilotWakeRun.processStartedAtMs(),
                        failInterrupted = { dead -> BackgroundChatRuntime.failInterruptedWakeRun(context, dead) },
                        failInactive = { inactive -> BackgroundChatRuntime.failInactiveWakeRun(context, inactive, nowMs) },
                    )
                    if (run?.isTerminal == false) {
                        // Terminal callbacks drain owed wakes under the same wake lock.
                        BackgroundChatRuntime.ensureStarted(context)
                        AutopilotWakeRun.recheckDelayMs(run.updatedAtMs, nowMs)
                    } else {
                        if (run != null) runCatching { AutopilotControl.recordRunState(context, token, run.state) }
                        null
                    }
                }
            },
            start = { startBatch(context, it) },
        )
        resume.recheckInMs?.let { scheduleDrainRecheck(context, it) }
    }

    /**
     * Re-examines a run that is only presumed live once its inactivity window closes. A process
     * that dies mid-run never delivers a terminal callback, and a wake that arrives while the run
     * still looks recent would otherwise leave its backlog owed forever.
     */
    private fun scheduleDrainRecheck(context: Context, delayMs: Long) {
        val app = context.applicationContext
        val generation = drainRecheck.incrementAndGet()
        io.launch {
            delay(delayMs)
            if (drainRecheck.get() != generation) return@launch
            wakeLock.withLock {
                if (available(app) && !stopped.get() && ensureLoaded(app)) {
                    runCatching { resumePending(app, wakeStore(app), System.currentTimeMillis()) }
                }
            }
        }
    }

    fun onRunFinished(
        context: Context,
        token: String,
        state: String,
        failure: String? = null,
        reply: suspend () -> Boolean,
    ) {
        serializeWake {
            runCatching { AutopilotControl.recordRunState(context, token, state) }
            runCatching { noteFailure(context, state, failure) }
            val hadReplyMapping = runCatching { reply() }.getOrDefault(false)
            if (!available(context) || !ensureLoaded(context)) return@serializeWake
            val control = AutopilotControl.state(context).value
            val store = wakeStore(context)
            val next = runCatching {
                store.finishRun(token, System.currentTimeMillis()) { startBatch(context, it) }
            }
            if (next.isSuccess && next.getOrNull() == null && hadReplyMapping && control.lastRunToken == token &&
                store.read().pending.none { it.owedRun } && shouldDisarmOnRunEnd(control, state)
            ) {
                AutopilotControl.disarm(context, "the run finished")
            }
        }
    }

    /**
     * Counts failed wakes across runs and stops a watch that keeps failing. One notification names
     * the count and the last failure, then the watch is off; nothing else is said about it.
     */
    private suspend fun noteFailure(context: Context, state: String, failure: String?) {
        val failures = AutopilotControl.recordOutcome(context, state, failure)
        if (!AutopilotFailurePolicy.shouldStop(failures)) return
        val lastFailure = AutopilotControl.state(context).value.lastFailure
        AutopilotControl.disarm(context, "stopped after repeated failures")
        AutopilotControl.setEnabled(context, false)
        notifyStopped(context, failures, lastFailure)
    }

    @Suppress("MissingPermission")
    private fun notifyStopped(context: Context, failures: Int, lastFailure: String?) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        val text = AutopilotFailurePolicy.stopMessage(failures, lastFailure)
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Autopilot", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            manager.notify(STOPPED_NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Autopilot stopped")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build())
        } catch (_: SecurityException) {
            // The stored state is authoritative; the watch stays off either way.
        }
    }

    private suspend fun startBatch(context: Context, batch: List<NotificationWakeEvent>): String? {
        val control = AutopilotControl.state(context).value
        val task = control.armedTaskPrompt
        if (stopped.get() || !control.enabled || task.isNullOrBlank()) return null
        return AutopilotWakeRun.startBatch(context, task, batch, control.armedAtMs)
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

    private fun fresh(at: Long, now: Long): Boolean = at > 0 && at <= now && now - at <= eventWindowMs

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
            val stored = wakeStore(context).read()
            mutable.update { it.copy(rule = stored.rule, error = null) }
        } catch (_: Exception) {
            loadFailed = true
            mutable.update { it.copy(rule = null, error = "Could not read the saved watch. Nothing will run until it is stopped or reset.") }
        }
        storageLoaded = true
        return !loadFailed
    }

    private fun wakeStore(context: Context): NotificationWakeStore {
        val file = metadataFile(context)
        return NotificationWakeStore(
            readSnapshot = {
                try {
                    file.readFully()
                } catch (_: FileNotFoundException) {
                    null
                }
            },
            writeSnapshot = { persist(file, it) },
        )
    }

    private fun persist(file: AtomicFile, expected: ByteArray) {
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
}
