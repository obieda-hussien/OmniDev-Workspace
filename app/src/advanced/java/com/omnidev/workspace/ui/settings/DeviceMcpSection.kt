package com.omnidev.workspace.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.mcp.server.DeviceMcpCallLog
import com.omnidev.workspace.data.mcp.server.DeviceMcpService
import com.omnidev.workspace.data.mcp.server.DeviceMcpSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The computer bridge: two switches, the token, the exact command, and the calls a computer made.
 *
 * The token is the only secret here and it is revocable in one tap; rotating it stops the running
 * bridge and renames the socket, so an old bridge cannot reconnect.
 */
@Composable
fun DeviceMcpSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var bridgeOn by remember { mutableStateOf(DeviceMcpSettings.bridgeEnabled(context)) }
    var actionsOn by remember { mutableStateOf(DeviceMcpSettings.actionsEnabled(context)) }
    var token by remember { mutableStateOf(DeviceMcpSettings.token(context)) }
    var copied by remember { mutableStateOf(false) }
    val calls by DeviceMcpCallLog.entries.collectAsState()

    fun applyBridge(enabled: Boolean) {
        DeviceMcpSettings.setBridgeEnabled(context, enabled)
        bridgeOn = enabled
        if (enabled) DeviceMcpService.start(context) else DeviceMcpService.stop(context)
    }

    fun rotate() {
        token = DeviceMcpSettings.rotateToken(context)
        if (bridgeOn) {
            DeviceMcpService.stop(context)
            DeviceMcpService.start(context)
        }
        copied = false
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Computer bridge (MCP)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Lets an agent on your computer read this phone's screen and, only if you allow it, act on it. " +
                    "Nothing is exposed to the network: the bridge is a device-side socket that only adb can reach.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Open the bridge")
                    Text(
                        "Shows a notification while it runs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = bridgeOn, onCheckedChange = { applyBridge(it) })
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Allow actions from a computer")
                    Text(
                        "Off by default. Reads and goal checks work without it. Actions still ask you before anything irreversible.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = actionsOn,
                    enabled = bridgeOn,
                    onCheckedChange = {
                        DeviceMcpSettings.setActionsEnabled(context, it)
                        actionsOn = it
                    }
                )
            }

            Text("Token", style = MaterialTheme.typography.labelLarge)
            Text(
                token.chunked(8).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(token))
                    copied = true
                }) { Text(if (copied) "Copied" else "Copy token") }
                OutlinedButton(onClick = { rotate() }) { Text("Rotate token") }
            }

            Text("On your computer", style = MaterialTheme.typography.labelLarge)
            Text(
                "adb forward tcp:127.0.0.1:8765 localabstract:${DeviceMcpSettings.socketName(context)}\n" +
                    "OMNI_MCP_TOKEN=<the token> python3 scripts/omni-mcp-bridge.py",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            TextButton(onClick = {
                clipboard.setText(
                    AnnotatedString(
                        "adb forward tcp:127.0.0.1:8765 localabstract:${DeviceMcpSettings.socketName(context)}"
                    )
                )
            }) { Text("Copy adb command") }

            if (calls.isNotEmpty()) {
                Text("Recent calls from a computer", style = MaterialTheme.typography.labelLarge)
                val format = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                calls.take(5).forEach { entry ->
                    Text(
                        "${format.format(Date(entry.at))}  ${entry.tool} ${entry.action} -> ${entry.verdict}" +
                            (entry.receipt?.let { "  ($it)" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                TextButton(onClick = { DeviceMcpCallLog.clear() }) { Text("Clear") }
            }
        }
    }
}
