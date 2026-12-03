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
import com.omnidev.workspace.data.auth.CalendarAccess
import com.omnidev.workspace.data.auth.CalendarPermission
import com.omnidev.workspace.data.tools.CalendarReadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CalendarAccessPanel() {
    val context = LocalContext.current
    var permissionName by rememberSaveable { mutableStateOf(CalendarPermission.READ.name) }
    val permission = CalendarPermission.valueOf(permissionName)
    val access = remember(context, permission) { CalendarAccess(context, permission) }
    val scope = rememberCoroutineScope()
    var enabled by remember(permission) { mutableStateOf<Boolean?>(null) }
    var email by rememberSaveable { mutableStateOf("") }
    // Only the selected account for result matching survives recreation.
    var pendingEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val busy = working || pendingEmail != null || enabled == null
    val selected = CalendarReadPolicy.address(email)

    LaunchedEffect(access) {
        enabled = withContext(Dispatchers.IO) { access.enabled() }
    }

    suspend fun finish(account: String, result: AuthorizationResult) {
        withContext(Dispatchers.IO) { access.connect(account, result) }
        enabled = true
        status = "${permission.label} is on for the selected account."
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val account = CalendarReadPolicy.address(pendingEmail)
        pendingEmail = null
        if (account == null) {
            status = "Calendar access was not enabled. Authorize again."
            return@rememberLauncherForActivityResult
        }
        val data = response.data
        if (response.resultCode != Activity.RESULT_OK || data == null) {
            status = "Google consent was cancelled. Calendar access did not change."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                finish(account, access.authorization.getAuthorizationResultFromIntent(data))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Google did not confirm the selected Calendar account and permission."
            } finally {
                working = false
            }
        }
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Google Calendar")
        CalendarPermission.entries.forEach { option ->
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
            CalendarPermission.READ -> "Read up to 10 upcoming events. Read access does not permit creating or deleting events."
            CalendarPermission.CREATE -> "Create one private timed event on your primary calendar after reviewing the exact title " +
                "and time. This does not permit reading upcoming events, inviting guests, editing or deleting events."
            CalendarPermission.DELETE -> "Delete one owned, private, non-recurring event without guests on your primary calendar. " +
                "You must confirm its exact title, date and event ID. Read and create access are separate."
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
                    status = "Calendar authorization failed. Check Play services and this build's Google OAuth registration."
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
                    status = if (removed) "This permission is off in Omni. Other permissions did not change."
                        else "Could not turn off Calendar access."
                } finally {
                    working = false
                }
            }
        }) { Text("Turn off: ${permission.label}") }
        Text("This controls Omni. To revoke Google consent itself, manage connected apps in your Google account.")
        if (status.isNotBlank()) Text(status)
    }
}
