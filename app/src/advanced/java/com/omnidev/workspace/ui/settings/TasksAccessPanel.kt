package com.omnidev.workspace.ui.settings

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.omnidev.workspace.data.auth.TasksAccess
import com.omnidev.workspace.data.tools.TasksReadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TasksAccessPanel() {
    val context = LocalContext.current
    val access = remember(context) { TasksAccess(context) }
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(access.enabled()) }
    var email by rememberSaveable { mutableStateOf("") }
    // Only the selected account for result matching survives recreation.
    var pendingEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val busy = working || pendingEmail != null
    val selected = TasksReadPolicy.address(email)

    suspend fun finish(account: String, result: AuthorizationResult) {
        withContext(Dispatchers.IO) { access.connect(account, result) }
        enabled = true
        status = "Tasks read access is on for the selected account."
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val account = TasksReadPolicy.address(pendingEmail)
        pendingEmail = null
        if (account == null) {
            status = "Tasks access was not enabled. Authorize again."
            return@rememberLauncherForActivityResult
        }
        val data = response.data
        if (response.resultCode != Activity.RESULT_OK || data == null) {
            status = "Google consent was cancelled. Tasks access did not change."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                finish(account, access.authorization.getAuthorizationResultFromIntent(data))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Google did not confirm the selected Tasks account and permission."
            } finally {
                working = false
            }
        }
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Google Tasks")
        Text(if (enabled) "Tasks access is on." else "Tasks access is off.")
        Text("Authorize an account already on this device. Omni can list task lists and read incomplete task titles and due dates for one selected list. It cannot create, edit, or complete tasks.")
        OutlinedTextField(email, { email = it.take(254) }, label = { Text("Google account email") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy && selected != null, onClick = {
            val account = selected ?: return@Button
            working = true
            status = ""
            scope.launch {
                try {
                    val result = access.authorize(account)
                    if (result.hasResolution()) {
                        pendingEmail = account
                        consent.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent)).build())
                    } else {
                        finish(account, result)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    pendingEmail = null
                    status = "Tasks authorization failed. Check Play services and this build's Google OAuth registration."
                } finally {
                    working = false
                }
            }
        }) { Text("Authorize Tasks read access") }
        TextButton(enabled = !busy && enabled, onClick = {
            working = true
            scope.launch {
                try {
                    val removed = withContext(Dispatchers.IO) { access.disconnect() }
                    enabled = !removed
                    status = if (removed) "Tasks access is off in Omni. Manage Google consent in your Google account."
                        else "Could not turn off Tasks access."
                } finally {
                    working = false
                }
            }
        }) { Text("Turn Tasks access off") }
        if (status.isNotBlank()) Text(status)
    }
}
