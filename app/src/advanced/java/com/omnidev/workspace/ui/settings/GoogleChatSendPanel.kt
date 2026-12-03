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
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.auth.GoogleChatSendAccess
import com.omnidev.workspace.data.tools.GoogleChatSendPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun GoogleChatSendPanel() {
    val context = LocalContext.current
    val access = remember(context) { GoogleChatSendAccess(context) }
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf(runCatching { access.targets() }.getOrDefault(emptyList())) }
    var email by rememberSaveable { mutableStateOf("") }
    var spaceInput by rememberSaveable { mutableStateOf("") }
    var pendingEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSpace by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val busy = working || pendingEmail != null || pendingSpace != null
    val selected = email.trim().lowercase(Locale.ROOT).takeIf(DriveReadPolicy::validEmail)
    val selectedSpace = spaceInput.trim().takeIf { GoogleChatSendPolicy.spaceId(it) != null }

    suspend fun finish(account: String, space: String, result: AuthorizationResult) {
        access.connect(account, space, result)
        targets = withContext(Dispatchers.IO) { access.targets() }
        status = "Google Chat sending is enabled for this account and space in Omni."
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val account = pendingEmail?.takeIf(DriveReadPolicy::validEmail)
        val space = pendingSpace?.takeIf { GoogleChatSendPolicy.spaceId(it) != null }
        pendingEmail = null
        pendingSpace = null
        val data = response.data
        if (account == null || space == null || response.resultCode != Activity.RESULT_OK || data == null) {
            status = "Consent was not completed for the selected account and space. Access did not change."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                finish(account, space, access.authorization.getAuthorizationResultFromIntent(data))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Google did not confirm the selected account, permission and already joined named space."
            } finally {
                working = false
            }
        }
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Send to Google Chat")
        Text(if (targets.isEmpty()) "Sending is off." else "Sending is enabled only for the pairs shown below.")
        Text("Choose an already joined, named space. Each exact message needs approval before it is sent. No direct messages or attachments.")
        OutlinedTextField(email, { email = it.take(254) }, label = { Text("Google account email") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(spaceInput, { spaceInput = it.take(135) }, label = { Text("Exact space name (spaces/ID)") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy && selected != null && selectedSpace != null, onClick = {
            val account = selected ?: return@Button
            val space = selectedSpace ?: return@Button
            working = true
            status = ""
            scope.launch {
                try {
                    val result = access.authorize(account)
                    if (result.hasResolution()) {
                        pendingEmail = account
                        pendingSpace = space
                        consent.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent)).build())
                    } else {
                        finish(account, space, result)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    pendingEmail = null
                    pendingSpace = null
                    status = "Google did not confirm this account and space. Check the space and this build's Google OAuth configuration."
                } finally {
                    working = false
                }
            }
        }) { Text("Authorize sending to this space") }
        for (target in targets) {
            Text("${target.account} • ${target.space}")
            TextButton(enabled = !busy, onClick = {
                working = true
                scope.launch {
                    try {
                        val removed = withContext(Dispatchers.IO) { access.disconnect(target) }
                        targets = withContext(Dispatchers.IO) { access.targets() }
                        status = if (removed) "Sending is off in Omni for this space." else "Could not turn off access."
                    } finally {
                        working = false
                    }
                }
            }) { Text("Turn off sending to this space") }
        }
        if (status.isNotBlank()) Text(status)
    }
}
