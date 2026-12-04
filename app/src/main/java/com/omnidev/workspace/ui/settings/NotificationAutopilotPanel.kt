package com.omnidev.workspace.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnidev.workspace.data.autopilot.AutopilotCandidate
import com.omnidev.workspace.data.autopilot.NotificationAutopilot
import java.text.DateFormat
import java.util.Date

@Composable
internal fun NotificationAutopilotEntry() {
    var open by remember { mutableStateOf(false) }
    TextButton(
        onClick = { open = true },
        modifier = Modifier.padding(horizontal = 12.dp)
    ) { Text("Notification Autopilot") }
    if (open) NotificationAutopilotDialog { open = false }
}

@Composable
private fun NotificationAutopilotDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val status by NotificationAutopilot.state.collectAsStateWithLifecycle()
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    var picked by remember { mutableStateOf<AutopilotCandidate?>(null) }
    var settingsFailure by remember { mutableStateOf(false) }
    fun stopDiscovery() {
        picked = null
        NotificationAutopilot.setDiscovery(false)
    }

    LaunchedEffect(context, supported) {
        if (supported) NotificationAutopilot.load(context)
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
    fun isUnambiguous(item: AutopilotCandidate): Boolean =
        ambiguousLabels[item.packageName to item.label] == 1
    AlertDialog(
        onDismissRequest = { stopDiscovery(); onDismiss() },
        title = { Text(if (candidate == null) "Notification Autopilot" else "Watch this conversation?") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Local alerts only. No replies are sent. No message content is saved.")
                when {
                    !supported -> Text("This pilot requires Android 11 or newer.")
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
                                    if (status.candidates.isEmpty())
                                        "Waiting for a new supported direct-message notification. Android might not identify every chat."
                                    else "Choose one conversation to watch. Only newly observed chats are shown."
                                )
                                status.candidates.forEach { item ->
                                    TextButton(
                                        enabled = isUnambiguous(item),
                                        onClick = { picked = item },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("${appName(item.packageName)}: ${item.label.take(80)}") }
                                }
                                if (ambiguousLabels.values.any { it > 1 }) {
                                    Text("Same-name conversations are disabled. Restart discovery and receive a new notification only from the intended conversation.")
                                }
                                TextButton(onClick = ::stopDiscovery) { Text("Stop finding conversations") }
                            } else {
                                Text("Find a direct conversation in WhatsApp, Telegram, or Messenger from a new notification.")
                                TextButton(onClick = { NotificationAutopilot.setDiscovery(true) }) {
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

private fun appName(packageName: String): String = when (packageName) {
    "com.whatsapp" -> "WhatsApp"
    "com.whatsapp.w4b" -> "WhatsApp Business"
    "org.telegram.messenger" -> "Telegram"
    "com.facebook.orca" -> "Messenger"
    else -> "Messaging app"
}
