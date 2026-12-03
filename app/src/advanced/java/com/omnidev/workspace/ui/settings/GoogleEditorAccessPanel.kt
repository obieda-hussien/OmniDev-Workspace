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

private data class EditorAccessChoice(val service: GoogleEditorService, val write: Boolean = false) {
    val key: String get() = when {
        !write -> service.name
        service == GoogleEditorService.DOCS -> "DOCS_APPEND"
        else -> "SHEETS_WRITE"
    }
    val label: String get() = when {
        !write -> "${service.label} read access"
        service == GoogleEditorService.DOCS -> "Google Docs create and append access"
        else -> "Google Sheets create and cell write access"
    }
}

private val editorAccessChoices = GoogleEditorService.entries.map { EditorAccessChoice(it) } +
    listOf(EditorAccessChoice(GoogleEditorService.DOCS, write = true),
        EditorAccessChoice(GoogleEditorService.SHEETS, write = true))

@Composable
internal fun GoogleEditorAccessPanel() {
    val context = LocalContext.current
    val access = remember(context) { GoogleEditorAccess(context) }
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var pending by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf<Map<EditorAccessChoice, List<String>>>(emptyMap()) }
    val busy = working || pending != null

    suspend fun refresh() {
        accounts = withContext(Dispatchers.IO) { editorAccessChoices.associateWith { access.accounts(it.service, it.write) } }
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
        val accessChoice = editorAccessChoices.firstOrNull { it.key == choice.getOrNull(0) }
        val account = choice.getOrNull(1)
        if (accessChoice == null || account == null || !DriveReadPolicy.validEmail(account) ||
            response.resultCode != Activity.RESULT_OK || response.data == null) {
            status = "Google consent was not completed. No new access was enabled."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                val result = access.authorization.getAuthorizationResultFromIntent(requireNotNull(response.data))
                access.connect(accessChoice.service, account, result, accessChoice.write)
                refresh()
                status = "${accessChoice.label} enabled."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Google did not verify the account and selected Google permission."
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
            "Requested read text may go to your selected AI provider.")
        Text("Docs writes are off by default, independent of reading. Create a blank document or append text to a file Google has authorized for Omni. An ID alone does not grant file access. Every write needs its own approval.")
        Text("Sheets writes are a separate permission. Create a blank spreadsheet or update an exact range in a spreadsheet Google has authorized for Omni. Sheets stores new values as raw data, not formulas.")
        OutlinedTextField(email, { email = it.take(254) }, label = { Text("Google account email") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        val normalized = email.trim().lowercase(Locale.ROOT)
        editorAccessChoices.forEach { accessChoice ->
            val enabledAccounts = accounts[accessChoice].orEmpty()
            Button(enabled = !busy && DriveReadPolicy.validEmail(normalized) && normalized !in enabledAccounts, onClick = {
                working = true
                scope.launch {
                    try {
                        val result = access.authorize(accessChoice.service, normalized, accessChoice.write)
                        val resolution = result.pendingIntent
                        if (result.hasResolution() && resolution != null) {
                            pending = arrayListOf(accessChoice.key, normalized)
                            consent.launch(IntentSenderRequest.Builder(resolution).build())
                        } else {
                            access.connect(accessChoice.service, normalized, result, accessChoice.write)
                            refresh()
                            status = "${accessChoice.label} enabled."
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        pending = null
                        status = "Could not authorize ${accessChoice.label}. Confirm the account is added to Android."
                    } finally {
                        working = false
                    }
                }
            }) { Text("Enable ${accessChoice.label}") }

            enabledAccounts.forEach { account ->
                TextButton(enabled = !busy, onClick = {
                    working = true
                    scope.launch {
                        try {
                            check(withContext(Dispatchers.IO) { access.disconnect(accessChoice.service, account, accessChoice.write) })
                            refresh()
                            status = "${accessChoice.label} disabled in Omni. Other Google permissions were not changed."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            status = "Could not disable ${accessChoice.label}. Try again."
                        } finally {
                            working = false
                        }
                    }
                }) { Text("Disable ${accessChoice.label} for $account") }
            }
        }
        if (status.isNotBlank()) Text(status)
    }
}
