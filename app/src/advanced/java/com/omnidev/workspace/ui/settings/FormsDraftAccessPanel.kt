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
import com.omnidev.workspace.data.auth.FormsDraftAccess
import com.omnidev.workspace.data.auth.DriveReadPolicy
import kotlinx.coroutines.CancellationException
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.Dispatchers
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FormsDraftAccessPanel() {
    val context = LocalContext.current
    val access = remember(context) { FormsDraftAccess(context) }
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf(runCatching { access.accounts() }.getOrDefault(emptyList())) }
    var deletionAccounts by remember {
        mutableStateOf(runCatching { accounts.filter(access::deletionEnabled).toSet() }.getOrDefault(emptySet()))
    }
    var email by rememberSaveable { mutableStateOf("") }
    // Only the selected account for result matching survives recreation.
    var pendingEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val busy = working || pendingEmail != null
    val selected = email.trim().lowercase(Locale.ROOT).takeIf(DriveReadPolicy::validEmail)

    suspend fun finish(account: String, result: AuthorizationResult) {
        withContext(Dispatchers.IO) { access.connect(account, result) }
        accounts = withContext(Dispatchers.IO) { access.accounts() }
        deletionAccounts = withContext(Dispatchers.IO) { accounts.filter(access::deletionEnabled).toSet() }
        status = "Forms draft creation is on for the selected account."
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val account = pendingEmail?.takeIf(DriveReadPolicy::validEmail)
        pendingEmail = null
        if (account == null) {
            status = "This permission was not enabled. Authorize again."
            return@rememberLauncherForActivityResult
        }
        val data = response.data
        if (response.resultCode != Activity.RESULT_OK || data == null) {
            status = "Google did not return a usable consent result. Access did not change."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                finish(account, access.authorization.getAuthorizationResultFromIntent(data))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiException) {
                status = "Google authorization did not complete (${error.statusCode})."
            } catch (_: Exception) {
                status = "Google did not confirm the selected account and permission."
            } finally {
                working = false
            }
        }
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Create Forms drafts")
        Text(if (accounts.isEmpty()) "Draft creation is off." else "Draft creation is on for the accounts shown below.")
        Text("Create unpublished drafts. Deleting standalone text questions has its own switch and always requires an exact approval. No publication, sharing, or responses.")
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
                    status = "Google authorization failed. Check Play services and this build's Google OAuth registration."
                } finally {
                    working = false
                }
            }
        }) { Text("Authorize draft creation") }
        for (account in accounts) {
            Text(account)
            val deletionEnabled = account in deletionAccounts
            TextButton(enabled = !busy, onClick = {
                working = true
                scope.launch {
                    try {
                        val changed = withContext(Dispatchers.IO) { access.setDeletionEnabled(account, !deletionEnabled) }
                        deletionAccounts = withContext(Dispatchers.IO) { accounts.filter(access::deletionEnabled).toSet() }
                        status = if (!changed) "Question deletion setting did not change." else if (deletionEnabled) {
                            "Question deletion is off for this account."
                        } else "Question deletion is on. Every deletion still requires your approval."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        status = "Question deletion setting did not change."
                    } finally {
                        working = false
                    }
                }
            }) { Text(if (deletionEnabled) "Turn off question deletion" else "Allow question deletion") }
            TextButton(enabled = !busy, onClick = {
                working = true
                scope.launch {
                    try {
                        val removed = withContext(Dispatchers.IO) { access.disconnect(account) }
                        accounts = withContext(Dispatchers.IO) { access.accounts() }
                        deletionAccounts = withContext(Dispatchers.IO) { accounts.filter(access::deletionEnabled).toSet() }
                        status = if (removed) "Access is off in Omni for this account." else "Could not turn off access."
                    } finally {
                        working = false
                    }
                }
            }) { Text("Turn off draft creation in Omni") }
        }
        if (status.isNotBlank()) Text(status)
    }
}
