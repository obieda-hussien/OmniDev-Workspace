package com.omnidev.workspace.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.omnidev.workspace.data.autopilot.YouTubeUploadWatch
import com.omnidev.workspace.domain.autopilot.YouTubeWatchPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun YouTubeWatchEntry() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("YouTube watch") }
    if (open) YouTubeWatchDialog { open = false }
}

@Composable
private fun YouTubeWatchDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val supported = Build.VERSION.SDK_INT >= 30
    var input by remember { mutableStateOf("") }
    var rule by remember { mutableStateOf<YouTubeUploadWatch.Rule?>(null) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    val notifications = remember(context) { NotificationManagerCompat.from(context) }
    var notificationsEnabled by remember(notifications) { mutableStateOf(notifications.areNotificationsEnabled()) }
    val notificationSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        notificationsEnabled = notifications.areNotificationsEnabled()
    }
    suspend fun refresh() {
        rule = withContext(Dispatchers.IO) { YouTubeUploadWatch.current(context.applicationContext) }
    }
    LaunchedEffect(context) {
        if (supported) refresh()
        busy = false
    }
    fun change(start: Boolean) {
        busy = true
        message = null
        val requested = input
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (start) YouTubeUploadWatch.start(context.applicationContext, requested)
                    else YouTubeUploadWatch.stop(context.applicationContext)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Could not save the change."
            } finally {
                refresh()
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("YouTube watch") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Looks for new uploads to one public channel. Android can delay the 15-minute checks.")
                Text("No sign-in, likes, or transcript summaries.")
                if (supported && !notificationsEnabled) {
                    Text("Notifications are off. You can still see the latest detected upload here.")
                    TextButton(onClick = {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        if (runCatching { notificationSettings.launch(intent) }.isFailure) {
                            message = "Could not open notification settings. Enable notifications in Android Settings."
                        }
                    }) { Text("Open notification settings") }
                }
                val active = rule
                when {
                    !supported -> Text("Requires Android 11 or newer.")
                    active != null -> {
                        Text("Watching: ${active.channel}")
                        if (active.failed) Text("The last check could not read this feed.")
                        val video = active.last
                        if (video != null) {
                            Text(video.title.ifBlank { "New upload" })
                            TextButton(onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=${video.video}"))
                                if (runCatching { context.startActivity(intent) }.isFailure) message = "Could not open YouTube."
                            }) { Text("Open video") }
                        } else Text("No new upload recorded yet.")
                        TextButton(onClick = { change(false) }, enabled = !busy) { Text("Stop watching") }
                        TextButton(onClick = {
                            notificationsEnabled = notifications.areNotificationsEnabled()
                            scope.launch { refresh() }
                        }, enabled = !busy) { Text("Refresh status") }
                    }
                    !busy -> {
                        OutlinedTextField(value = input, onValueChange = { input = it.take(180) },
                            label = { Text("YouTube channel ID or /channel/ URL") }, singleLine = true)
                        TextButton(onClick = { change(true) }, enabled = YouTubeWatchPolicy.channelId(input) != null) {
                            Text("Start watching")
                        }
                    }
                }
                message?.let { Text(it) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Done") } },
    )
}
