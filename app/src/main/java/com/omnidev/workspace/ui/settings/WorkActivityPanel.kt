package com.omnidev.workspace.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.background.BackgroundChatTaskStore
import com.omnidev.workspace.domain.activity.WorkActivitySummary
import com.omnidev.workspace.domain.activity.summarizeWorkActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WorkActivityEntry() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Work activity") }
    if (open) WorkActivityDialog { open = false }
}

@Composable
private fun WorkActivityDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var summary by remember { mutableStateOf<WorkActivitySummary?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(context, revision) {
        loading = true
        unavailable = false
        summary = null
        try {
            summary = withContext(Dispatchers.IO) {
                summarizeWorkActivity(BackgroundChatTaskStore.all(context.applicationContext).asSequence().map { it.state })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable = true
        } finally {
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Work activity") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Last recorded status of in-app runs. Refresh for a new snapshot.")
                val current = summary
                when {
                    loading -> Text("Loading…")
                    unavailable || current == null -> Text("Work history isn’t available.")
                    current == WorkActivitySummary() -> Text("No run status is available in this snapshot.")
                    else -> {
                        Text("Running: ${current.running} · Recovering: ${current.recovering}")
                        Text("Waiting for network: ${current.waitingNetwork}")
                        Text("Completed: ${current.completed} · Failed: ${current.failed} · Cancelled: ${current.cancelled}")
                        if (current.unknown > 0) Text("Unknown status: ${current.unknown}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { revision++ }, enabled = !loading) { Text("Refresh") } },
    )
}
