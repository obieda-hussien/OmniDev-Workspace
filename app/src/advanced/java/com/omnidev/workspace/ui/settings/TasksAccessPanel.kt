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
import androidx.compose.runtime.LaunchedEffect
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
import com.omnidev.workspace.data.auth.TasksPermission
import com.omnidev.workspace.data.tools.TasksReadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TasksAccessPanel() {
    val context = LocalContext.current
    var permissionName by rememberSaveable { mutableStateOf(TasksPermission.READ.name) }
    val permission = TasksPermission.valueOf(permissionName)
    val access = remember(context, permission) { TasksAccess(context, permission) }
    val scope = rememberCoroutineScope()
    var enabled by remember(permission) { mutableStateOf<Boolean?>(null) }
    var email by rememberSaveable { mutableStateOf("") }
    // Only the selected account for result matching survives recreation.
    var pendingEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val busy = working || pendingEmail != null || enabled == null
    val selected = TasksReadPolicy.address(email)

    LaunchedEffect(access) {
        enabled = withContext(Dispatchers.IO) { access.enabled() }
    }

    suspend fun finish(account: String, result: AuthorizationResult) {
        withContext(Dispatchers.IO) { access.connect(account, result) }
        enabled = true
        status = "${permission.label} is on for the selected account."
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
        TasksPermission.entries.forEach { option ->
            TextButton(enabled = !busy && option != permission, onClick = {
                status = ""
                permissionName = option.name
            }) { Text(if (option == permission) "Selected: ${option.label}" else option.label) }
        }
        Text(when (enabled) {
            true -> "This permission is on."
            false -> "This permission is off."
            null -> "Checking local permission."
        })
        Text(when (permission) {
            TasksPermission.READ -> "List task lists and read incomplete tasks in one selected list. No writes."
            TasksPermission.WRITE -> "Find targets in one selected list, then create or complete one personal task after review. " +
                "No deletions or assigned task edits."
            TasksPermission.DELETE -> "Allows permanent deletion only after approving the exact account, list and one personal task. " +
                "Tasks with links or subtasks and tasks assigned by Docs or Chat cannot be deleted. No bulk deletions."
        })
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
        }) { Text("Authorize: ${permission.label}") }
        TextButton(enabled = !busy && enabled == true, onClick = {
            working = true
            scope.launch {
                try {
                    val removed = withContext(Dispatchers.IO) { access.disconnect() }
                    enabled = !removed
                    status = if (removed) "This permission is off in Omni. Your other Tasks permission did not change."
                        else "Could not turn off Tasks access."
                } finally {
                    working = false
                }
            }
        }) { Text("Turn off: ${permission.label}") }
        Text("To revoke Google consent itself, manage connected apps in your Google account.")
        if (status.isNotBlank()) Text(status)
    }
}
