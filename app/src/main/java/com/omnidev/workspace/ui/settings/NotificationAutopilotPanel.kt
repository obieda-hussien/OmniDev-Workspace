package com.omnidev.workspace.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnidev.workspace.data.autopilot.AutopilotCandidate
import com.omnidev.workspace.data.autopilot.AutopilotRunHistory
import com.omnidev.workspace.data.autopilot.AutopilotRunHistoryStore
import com.omnidev.workspace.data.autopilot.WakeHistoryEntry
import com.omnidev.workspace.data.ipc.ExternalApprovals
import com.omnidev.workspace.data.ipc.ExternalEffectGrant
import com.omnidev.workspace.data.ipc.ExternalRefusal
import com.omnidev.workspace.data.autopilot.AutopilotControl
import com.omnidev.workspace.data.autopilot.AutopilotControlState
import com.omnidev.workspace.data.autopilot.NotificationAutopilot
import com.omnidev.workspace.data.background.BackgroundChatRuntime
import com.omnidev.workspace.domain.autopilot.WhatsAppWatchCommand
import com.omnidev.workspace.ui.lifecycle.rememberHostResumed
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
internal fun NotificationAutopilotEntry() {
    var open by remember { mutableStateOf(false) }
    TextButton(
        onClick = { open = true },
        modifier = Modifier.padding(horizontal = 12.dp)
    ) { Text("Notification Autopilot") }
    if (open) NotificationAutopilotDialog(onDismiss = { open = false })
}

@Composable
internal fun NotificationAutopilotDialog(
    onDismiss: () -> Unit,
    request: WhatsAppWatchCommand? = null,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val status by NotificationAutopilot.state.collectAsStateWithLifecycle()
    val supported = remember(context) { NotificationAutopilot.supported(context) }
    val resumed = rememberHostResumed()
    var picked by remember { mutableStateOf<AutopilotCandidate?>(null) }
    var settingsFailure by remember { mutableStateOf(false) }
    fun stopDiscovery() {
        picked = null
        NotificationAutopilot.setDiscovery(false)
    }

    LaunchedEffect(context, supported) {
        if (supported) NotificationAutopilot.load(context)
    }
    LaunchedEffect(request, resumed, status.connected, status.rule != null) {
        if (request != null && supported && resumed && status.connected && status.rule == null) {
            NotificationAutopilot.setDiscovery(true, request)
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> stopDiscovery()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stopDiscovery()
        }
    }

    val candidate = picked
    val rule = status.rule
    val ambiguousLabels = status.candidates.groupingBy { it.packageName to it.label }.eachCount()
    fun isUnambiguous(item: AutopilotCandidate): Boolean = NotificationAutopilot.selectable(item, status)
    val candidates = status.candidates.filter { request == null || status.discoveryScope == request }
    val ambiguous = if (request != null) candidates.size > 1 else ambiguousLabels.values.any { it > 1 }
    AlertDialog(
        onDismissRequest = { stopDiscovery(); onDismiss() },
        title = { Text(if (candidate == null) "Notification Autopilot" else "Watch this conversation?") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AutopilotControls()
                // The first sentence he reads, two lines above the wake history. It has to be true:
                // a woken run can send its reply, and Recent wakes keeps the opening of that reply.
                Text(
                    "It works from notifications on this phone. A woken run can send its reply into the " +
                        "conversation when your armed task allows it, and what it did is kept in Recent " +
                        "wakes - including the opening of that reply - so you can check it."
                )
                if (request != null) {
                    Text("WhatsApp: ${request.label}")
                    if (request.requestedAutoReply) {
                        Text("Automatic replies are not available. You can start alerts instead.")
                    }
                }
                when {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> Text("This pilot requires Android 11 or newer.")
                    !supported -> Text("The notification listener is not available in this build.")
                    candidate != null -> {
                        Text("${appName(candidate.packageName)}: ${candidate.label.take(80)}")
                        Text("Omni will watch only this conversation, starting with new notifications.")
                        candidate.directReplyOffered?.let { offered ->
                            Text(if (offered) "This notification offers a direct-reply action. Omni won't use it in this pilot."
                                 else "This notification doesn't offer a supported direct-reply action.")
                        }
                    }
                    else -> {
                        if (rule != null) {
                            Text("Watch active: ${appName(rule.packageName)}")
                            if (request != null) Text("Stop the current watch before choosing a different conversation.")
                            Text("Matching events: ${rule.matchedCount}")
                            if (rule.lastMatchedAtMs > 0) {
                                val time = remember(rule.lastMatchedAtMs) {
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(Date(rule.lastMatchedAtMs))
                                }
                                Text("Last observed: $time")
                            } else {
                                Text("No matching notification observed yet.")
                            }
                            TextButton(onClick = { NotificationAutopilot.stop(context) }) {
                                Text("Stop watch")
                            }
                        }
                        if (!status.connected) {
                            Text("Android notification listener is disconnected. Nothing is being watched right now.")
                            TextButton(onClick = {
                                settingsFailure = runCatching {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }.isFailure
                            }) { Text("Open notification access settings") }
                            if (settingsFailure) Text("Open Notification access in Android settings to continue.")
                        } else if (rule == null) {
                            if (status.discovering) {
                                Text(
                                    when {
                                        request != null && candidates.isEmpty() ->
                                            "Waiting for a new direct notification with this exact name. Android might not identify every chat."
                                        candidates.isEmpty() ->
                                            "Waiting for a new supported direct-message notification. Android might not identify every chat."
                                        else -> "Choose one conversation to watch. Only newly observed chats are shown."
                                    }
                                )
                                candidates.forEach { item ->
                                    TextButton(
                                        enabled = isUnambiguous(item),
                                        onClick = {
                                            if (request != null) NotificationAutopilot.start(context, item)
                                            else picked = item
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val name = "${appName(item.packageName)}: ${item.label.take(80)}"
                                        Text(if (request != null) "Start alerts for $name" else name)
                                    }
                                }
                                if (ambiguous) {
                                    Text("Same-name conversations are disabled. Restart discovery and receive a new notification only from the intended conversation.")
                                }
                                if (request == null) {
                                    TextButton(onClick = ::stopDiscovery) { Text("Stop finding conversations") }
                                } else if (ambiguous) {
                                    TextButton(onClick = { NotificationAutopilot.setDiscovery(true, request) }) {
                                        Text("Restart discovery")
                                    }
                                }
                            } else {
                                Text("Find a direct conversation in WhatsApp, Telegram, or Messenger from a new notification.")
                                TextButton(onClick = { NotificationAutopilot.setDiscovery(true, request) }) {
                                    Text("Find a conversation")
                                }
                            }
                        }
                        status.error?.let { error ->
                            Text(error, color = MaterialTheme.colorScheme.error)
                            if (rule == null) TextButton(onClick = { NotificationAutopilot.stop(context) }) {
                                Text("Reset saved watch")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (candidate == null) {
                TextButton(onClick = { stopDiscovery(); onDismiss() }) { Text("Done") }
            } else {
                TextButton(
                    enabled = status.connected && status.discovering && rule == null &&
                        candidate in status.candidates && isUnambiguous(candidate),
                    onClick = {
                        NotificationAutopilot.start(context, candidate)
                        picked = null
                    }
                ) { Text("Start watch") }
            }
        },
        dismissButton = if (candidate == null) null else {
            { TextButton(onClick = { picked = null }) { Text("Back") } }
        }
    )
}

@Composable
private fun AutopilotControls() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var control by remember(context) { mutableStateOf<StateFlow<AutopilotControlState>?>(null) }
    var loadFailed by remember(context) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        try {
            control = AutopilotControl.state(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    fun save(change: suspend () -> Unit) {
        if (saving) return
        saving = true
        saveFailed = false
        scope.launch {
            try {
                change()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                saving = false
            }
        }
    }

    val current = control
    if (current == null) {
        Text(if (loadFailed) "Autopilot state is unavailable." else "Loading autopilot state…")
        return
    }
    val state by current.collectAsStateWithLifecycle()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (state.enabled) "Autopilot is on" else "Autopilot is off")
        Switch(
            checked = state.enabled,
            onCheckedChange = { enabled -> save { AutopilotControl.setEnabled(context, enabled) } },
            enabled = !saving,
            modifier = Modifier.semantics { contentDescription = "Autopilot" },
        )
    }
    var draft by remember { mutableStateOf("") }
    val prompt = state.armedTaskPrompt
    if (prompt == null) {
        Text("No task armed.")
        Text("Write the standing task once. It runs each time the watched conversation posts a new message.")
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(AUTOPILOT_TASK_CHARS) },
            label = { Text("Standing task") },
            minLines = 2,
            enabled = !saving,
            modifier = Modifier.fillMaxWidth()
                .semantics { contentDescription = "Standing autopilot task" },
        )
        TextButton(
            enabled = !saving && draft.isNotBlank(),
            onClick = {
                val task = draft.trim()
                // The owner typed these words himself, so they also carry his limit for a wake;
                // ReplyGate still refuses anything that is not a plain, affirmative instruction.
                save {
                    AutopilotControl.arm(context, task, by = "user", instruction = task)
                    // Arming is the same state the tool writes, so it turns the switch on here too:
                    // an armed task with the switch off would never run. The switch stays the one
                    // place to turn it off again.
                    AutopilotControl.setEnabled(context, true)
                    draft = ""
                }
            },
        ) { Text("Arm task") }
    } else {
        val armedBy = if (state.armedBy == "agent") "the agent" else "you"
        Text("Armed task: $prompt")
        Text("Armed by $armedBy on ${formatAutopilotTime(state.armedAtMs)}")
        TextButton(
            enabled = !saving,
            onClick = { save { AutopilotControl.disarm(context, "Disarmed in settings") } },
        ) { Text("Disarm") }
        // A dozing phone delivers notifications late. The window is the same value the listener
        // and the stored watch policy read, so the setting cannot disagree with itself.
        suspend fun applyWindow(minutes: Int) {
            val clamped = AutopilotControlState.clampWindowMinutes(minutes)
            AutopilotControl.setEventWindow(context, clamped)
            NotificationAutopilot.setEventWindow(clamped)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Late events: judged up to ${state.eventWindowMinutes} min")
            Row {
                TextButton(
                    enabled = !saving && state.eventWindowMinutes > AutopilotControlState.MIN_EVENT_WINDOW_MINUTES,
                    onClick = { save { applyWindow(state.eventWindowMinutes - 5) } },
                ) { Text("-5") }
                TextButton(
                    enabled = !saving && state.eventWindowMinutes < AutopilotControlState.MAX_EVENT_WINDOW_MINUTES,
                    onClick = { save { applyWindow(state.eventWindowMinutes + 5) } },
                ) { Text("+5") }
            }
        }
    }
    // What the autopilot has been doing, and a way to stop a run from here.
    var wakes by remember(context) { mutableStateOf<List<WakeHistoryEntry>>(emptyList()) }
    LaunchedEffect(context) {
        while (true) {
            wakes = AutopilotRunHistory.read(context)
            delay(5_000L)
        }
    }
    if (wakes.isNotEmpty()) {
        WakeHistoryRows(
            entries = wakes,
            onStop = { token ->
                BackgroundChatRuntime.ensureStarted(context)
                BackgroundChatRuntime.cancel(token)
                wakes = AutopilotRunHistory.read(context)
            },
        )
    }
    // What connected apps asked for and did not get, and what he has allowed them. A refusal is a
    // question he is being asked, so it is shown here with the app, the step and the target, and the
    // answer is one tap.
    var refusals by remember(context) { mutableStateOf<List<ExternalRefusal>>(emptyList()) }
    var grants by remember(context) { mutableStateOf<List<ExternalEffectGrant>>(emptyList()) }
    LaunchedEffect(context) {
        while (true) {
            refusals = ExternalApprovals.refusals(context)
            grants = ExternalApprovals.grants(context)
            delay(5_000L)
        }
    }
    if (refusals.isNotEmpty()) {
        Text("Connected apps asking for something")
        refusals.forEach { refusal ->
            val app = refusal.callerAppName.ifBlank { refusal.callerPackage }
            Text(app + " • " + refusal.operation.replace('_', ' '))
            refusal.effect?.let { effect ->
                Text(effect.path)
                TextButton(
                    onClick = {
                        save {
                            grants = ExternalApprovals.grant(context, ExternalEffectGrant(refusal.callerPackage, effect))
                        }
                    },
                ) { Text("Allow this file deletion for " + app) }
            } ?: Text("This operation cannot be approved here.")
        }
    }
    if (grants.isNotEmpty()) {
        Text("Allowed for connected apps")
        grants.forEach { grant ->
            Text(
                grant.callerPackage + " • delete file • " + grant.effect.path
            )
            TextButton(
                onClick = {
                    save {
                        ExternalApprovals.revoke(context, grant)
                        grants = ExternalApprovals.grants(context)
                    }
                },
            ) { Text("Remove") }
        }
    }
    state.lastRunState?.let { runState ->
        val label = runState.lowercase().replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
        Text("Last run: $label on ${formatAutopilotTime(state.lastRunAtMs)}")
    }
    if (saveFailed) Text("Couldn't save the autopilot change.", color = MaterialTheme.colorScheme.error)
}

private const val AUTOPILOT_TASK_CHARS = 2_000

/**
 * The recent wakes, as the owner reads them. Its own composable so a test can render one and look at it:
 * the line carries what the run noted, what it ended with, and the reply verdict, and how much of that
 * fits is a question about the pixels, not about the string.
 */
@Composable
internal fun WakeHistoryRows(
    entries: List<WakeHistoryEntry>,
    onStop: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Recent wakes")
        entries.forEach { entry ->
            val who = entry.conversationLabel?.let { "$it on ${appName(entry.packageName)}" }
                ?: appName(entry.packageName)
            Text("$who • ${formatAutopilotTime(entry.startedAtMs)}")
            Text(wakeLine(entry))
            if (entry.outcome == AutopilotRunHistoryStore.RUNNING) {
                TextButton(onClick = { onStop(entry.token) }) { Text("Stop this wake") }
            }
        }
    }
}

/**
 * One entry as the owner reads it: the outcome and how late it was, then what the run noted while it
 * went - what it spent, what the scope gate refused - and then how it ended. What the run noted comes
 * first because a charge cannot be undone by reading it later.
 */
internal fun wakeLine(entry: WakeHistoryEntry): String {
    val late = if (entry.lateByMs > 0) " • late by ${entry.lateByMs / 60_000L} min" else ""
    val detail = listOf(entry.notes, entry.detail)
        .filter { it.isNotBlank() }
        .joinToString(" • ")
        .takeIf { it.isNotBlank() }
        ?.let { " • $it" }
        .orEmpty()
    return "${wakeOutcomeLabel(entry.outcome)}$late$detail"
}

private fun wakeOutcomeLabel(outcome: String): String = when (outcome) {
    AutopilotRunHistoryStore.RUNNING -> "Running"
    "COMPLETED" -> "Finished"
    "FAILED" -> "Failed"
    "CANCELLED" -> "Stopped"
    else -> outcome.lowercase().replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
}

private fun formatAutopilotTime(timeMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timeMs))

private fun appName(packageName: String): String = when (packageName) {
    "com.whatsapp" -> "WhatsApp"
    "com.whatsapp.w4b" -> "WhatsApp Business"
    "org.telegram.messenger" -> "Telegram"
    "com.facebook.orca" -> "Messenger"
    else -> "Messaging app"
}
