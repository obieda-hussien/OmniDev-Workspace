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
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.data.auth.GoogleEditorAccess
import com.omnidev.workspace.data.auth.GoogleEditorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun GoogleEditorAccessPanel() {
    val context = LocalContext.current
    val access = remember(context) { GoogleEditorAccess(context) }
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var pending by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf<Map<GoogleEditorService, List<String>>>(emptyMap()) }
    val busy = working || pending != null

    suspend fun refresh() {
        accounts = withContext(Dispatchers.IO) { GoogleEditorService.entries.associateWith(access::accounts) }
    }

    LaunchedEffect(access) {
        try {
            refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "Local Google editor permissions could not be loaded."
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val choice = pending ?: return@rememberLauncherForActivityResult
        pending = null
        val service = GoogleEditorService.entries.firstOrNull { it.name == choice.getOrNull(0) }
        val account = choice.getOrNull(1)
        if (service == null || account == null || !DriveReadPolicy.validEmail(account) ||
            response.resultCode != Activity.RESULT_OK || response.data == null) {
            status = "Google consent was not completed. No new access was enabled."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                val result = access.authorization.getAuthorizationResultFromIntent(requireNotNull(response.data))
                access.connect(service, account, result)
                refresh()
                status = "${service.label} read access enabled."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Google did not verify the account and selected read scope."
            } finally {
                working = false
            }
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Google Docs, Sheets & Slides")
        Text("Each service is off until enabled independently for an Android Google account.")
        Text("Google grants account-wide read-only scope for each chosen service. Omni reads only an exact resource you ask for. " +
            "Requested text may go to your selected AI provider. No edits or writes.")
        OutlinedTextField(email, { email = it.take(254) }, label = { Text("Google account email") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        val normalized = email.trim().lowercase(Locale.ROOT)
        GoogleEditorService.entries.forEach { service ->
            val enabledAccounts = accounts[service].orEmpty()
            Button(enabled = !busy && DriveReadPolicy.validEmail(normalized) && normalized !in enabledAccounts, onClick = {
                working = true
                scope.launch {
                    try {
                        val result = access.authorize(service, normalized)
                        val resolution = result.pendingIntent
                        if (result.hasResolution() && resolution != null) {
                            pending = arrayListOf(service.name, normalized)
                            consent.launch(IntentSenderRequest.Builder(resolution).build())
                        } else {
                            access.connect(service, normalized, result)
                            refresh()
                            status = "${service.label} read access enabled."
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        pending = null
                        status = "Could not authorize ${service.label}. Confirm the account is added to Android."
                    } finally {
                        working = false
                    }
                }
            }) { Text("Enable ${service.label} read access") }

            enabledAccounts.forEach { account ->
                TextButton(enabled = !busy, onClick = {
                    working = true
                    scope.launch {
                        try {
                            check(withContext(Dispatchers.IO) { access.disconnect(service, account) })
                            refresh()
                            status = "${service.label} disabled in Omni. Other Google services were not changed."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            status = "Could not disable ${service.label}. Try again."
                        } finally {
                            working = false
                        }
                    }
                }) { Text("Disable ${service.label} for $account") }
            }
        }
        if (status.isNotBlank()) Text(status)
    }
}
