package com.omnidev.workspace.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.omnidev.workspace.data.auth.GmailAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun GmailAccessPanel() {
    val context = LocalContext.current
    val access = remember(context) { GmailAccess(context) }
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf(runCatching { access.accounts() }.getOrDefault(emptyMap())) }
    var email by remember { mutableStateOf("") }
    var read by remember { mutableStateOf(true) }
    var send by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }

    suspend fun finish(selection: Pair<String, Set<String>>, result: AuthorizationResult) {
        withContext(Dispatchers.IO) { access.connect(selection.first, selection.second, result) }
        accounts = access.accounts()
        status = "Connected ${selection.first}."
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val selection = pending ?: return@rememberLauncherForActivityResult
        pending = null
        scope.launch {
            try {
                if (response.resultCode != android.app.Activity.RESULT_OK || response.data == null) {
                    status = "Google consent was cancelled."
                } else {
                    finish(selection, access.authorization.getAuthorizationResultFromIntent(requireNotNull(response.data)))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Google did not confirm the selected account and permissions."
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Google and Gmail")
        Text("Choose an account already added to Android and select the Gmail permissions Omni can use.")
        OutlinedTextField(email, { email = it.take(254) }, label = { Text("Google account email") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        Row { Checkbox(read, { read = it }, enabled = !busy); Text("Read mail") }
        Row { Checkbox(send, { send = it }, enabled = !busy); Text("Send mail with approval") }
        Button(enabled = !busy && GmailAccess.validAddress(email.trim()) && (read || send), onClick = {
            val address = email.trim().lowercase(Locale.ROOT)
            val selected = buildSet { if (read) add(GmailAccess.READ); if (send) add(GmailAccess.SEND) }
            val selection = address to selected
            busy = true
            status = ""
            scope.launch {
                try {
                    val result = access.authorize(address, selected)
                    if (result.hasResolution()) {
                        val resolution = checkNotNull(result.pendingIntent)
                        pending = selection
                        consent.launch(IntentSenderRequest.Builder(resolution).build())
                    } else {
                        finish(selection, result)
                        busy = false
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    pending = null
                    busy = false
                    status = "Google authorization failed. Check Play services and this build's OAuth registration."
                }
            }
        }) { Text("Authorize with Google") }
        if (status.isNotBlank()) Text(status)
        for ((address, permissions) in accounts) {
            Text(address)
            Text(listOfNotNull("Read".takeIf { GmailAccess.READ in permissions },
                "Send".takeIf { GmailAccess.SEND in permissions }).joinToString(" · "))
            TextButton(enabled = !busy, onClick = {
                if (access.disconnect(address)) accounts = access.accounts()
                else status = "Could not disconnect this account from Omni."
            }) { Text("Disconnect from Omni") }
        }
    }
}
