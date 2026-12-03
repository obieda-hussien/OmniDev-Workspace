package com.omnidev.workspace.ui.settings

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.core.policy.AndroidScopedAutoApprovalSession
import com.omnidev.workspace.core.policy.ScopedAutoApproval
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.tools.DriveAutoTrash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Rule creation is reachable only from native owner settings, never tool arguments or web content. */
@Composable
internal fun DriveAutoTrashPanel(account: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rules = AndroidScopedAutoApprovalSession.rules
    var refresh by remember { mutableStateOf(0) }
    val enabled = remember(refresh) { rules.isEnabled(DriveAutoTrash.operation) }
    var id by remember(account) { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<DriveAutoTrash.Preview?>(null) }
    var ticket by remember { mutableStateOf<ScopedAutoApproval.PendingNativeReview?>(null) }
    var authenticating by remember { mutableStateOf(false) }
    val authentication = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = ticket
        ticket = null
        authenticating = false
        val saved = pending?.let { rules.finishNativeReview(it, result.resultCode == Activity.RESULT_OK) }
        status = if (saved != null) "Rule active for one attempt on the reviewed file, for up to 15 minutes."
        else "No automatic trash rule was enabled."
        refresh++
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ScopedAutoApprovalSettings(rules, showRename = false, onChanged = { refresh++ })
        if (enabled) {
            Text("Create a rule for one owned, private Drive file. This does not move the file now.")
            OutlinedTextField(id, { id = it.take(128) }, label = { Text("Exact Drive file ID") },
                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !loading && !authenticating)
            Button(enabled = !loading && !authenticating && DriveReadPolicy.validEmail(account) &&
                DriveReadPolicy.acceptId(id), onClick = {
                val selected = id
                loading = true
                scope.launch {
                    try {
                        val checked = DriveAutoTrash.prepare(context, account, selected)
                        val candidate = rules.beginNativeReview(checked.target, 15L * 60_000, 1)
                        if (candidate != null) {
                            preview = checked
                            ticket = candidate
                            status = ""
                        } else status = "No rule was issued. Confirm the separate trash switch is enabled."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        status = "Cannot verify a private file you own. Check the file ID and linked account."
                    } finally { loading = false }
                }
            }) { Text("Review one-file trash rule") }
        }
        if (status.isNotBlank()) Text(status)
    }
    preview?.let { shown ->
        fun dismiss() {
            val pending = ticket
            preview = null
            ticket = null
            pending?.let { rules.finishNativeReview(it, false) }
        }
        AlertDialog(onDismissRequest = ::dismiss, title = { Text("Allow the next move to trash?") },
            text = { Text("Account: ${shown.target.account}\nFile: ${shown.name}\nID: ${shown.target.resource}\n" +
                "One attempt within 15 minutes, only while the file and permission are unchanged. Never permanently deletes the file.") },
            dismissButton = { TextButton(onClick = ::dismiss) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    @Suppress("DEPRECATION")
                    val action = keyguard?.takeIf { it.isDeviceSecure }
                        ?.createConfirmDeviceCredentialIntent("Authorize one Drive trash rule", "Confirm your device lock.")
                    if (action == null) {
                        dismiss()
                        status = "Device authentication is unavailable. No rule was enabled."
                    } else {
                        preview = null
                        authenticating = true
                        try { authentication.launch(action) }
                        catch (_: RuntimeException) {
                            dismiss()
                            authenticating = false
                            status = "Device authentication could not start. No rule was enabled."
                        }
                    }
                }) { Text("Authenticate and allow once") }
            }
        )
    }
}
