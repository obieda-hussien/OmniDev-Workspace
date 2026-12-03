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
import com.omnidev.workspace.data.auth.DriveAccess
import com.omnidev.workspace.data.auth.DriveGrant
import com.omnidev.workspace.data.auth.DriveReadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun DriveAccessPanel() {
    val context = LocalContext.current
    var grantName by rememberSaveable { mutableStateOf(DriveGrant.READ.name) }
    val grant = DriveGrant.valueOf(grantName)
    val access = remember(context, grant) { DriveAccess(context, grant) }
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var pendingEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var accounts by remember(grant) { mutableStateOf<List<String>>(emptyList()) }
    val busy = working || pendingEmail != null

    suspend fun refresh() {
        accounts = withContext(Dispatchers.IO) { access.accounts() }
    }

    LaunchedEffect(access) {
        try { refresh() } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = "Local Google Drive permissions could not be loaded." }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val account = pendingEmail ?: return@rememberLauncherForActivityResult
        pendingEmail = null
        if (response.resultCode != Activity.RESULT_OK || response.data == null) {
            status = "Google Drive consent was cancelled. No new access was enabled."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                val result = access.authorization.getAuthorizationResultFromIntent(requireNotNull(response.data))
                access.connect(account, result)
                refresh()
                status = "Google Drive: ${grant.label} enabled in Omni."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "Google did not verify the selected account and Drive consent." }
            finally { working = false }
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Google Drive")
        DriveGrant.entries.forEach { option ->
            TextButton(enabled = !busy && grant != option, onClick = {
                status = ""
                grantName = option.name
            }) { Text(if (grant == option) "Selected: ${option.label}" else option.label) }
        }
        Text(if (grant == DriveGrant.READ)
            "Read-only. On request, supported file text may go to your selected AI provider."
        else "Only files Google authorizes for Omni. This switch does not approve actions. Review each exact change before it runs.")
        if (grant == DriveGrant.TRASH) Text("Moves files to trash. Permanent deletion is not supported.")
        if (grant == DriveGrant.SHARE) Text("Only named recipients. No public links or ownership transfer.")
        OutlinedTextField(email, { email = it.take(254) }, label = { Text("Google account email") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        val normalized = email.trim().lowercase(Locale.ROOT)
        Button(enabled = !busy && DriveReadPolicy.validEmail(normalized) && normalized !in accounts, onClick = {
            working = true
            scope.launch {
                try {
                    val result = access.authorize(normalized)
                    val resolution = result.pendingIntent
                    if (result.hasResolution() && resolution != null) {
                        pendingEmail = normalized
                        consent.launch(IntentSenderRequest.Builder(resolution).build())
                    } else {
                        access.connect(normalized, result)
                        refresh()
                        status = "Google Drive: ${grant.label} enabled in Omni."
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    pendingEmail = null
                    status = "Could not authorize Google Drive. Confirm the account is added to Android and try again."
                } finally { working = false }
            }
        }) { Text("Enable: ${grant.label}") }

        accounts.forEach { account ->
            Text(account)
            TextButton(enabled = !busy, onClick = {
                working = true
                scope.launch {
                    try {
                        check(withContext(Dispatchers.IO) { access.disconnect(account) })
                        refresh()
                        status = "This Drive permission is off in Omni. Other permissions were not changed."
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = "Could not disable Drive access. Try again." }
                    finally { working = false }
                }
            }) { Text("Turn off: ${grant.label}") }
        }
        if (grant == DriveGrant.TRASH && normalized in accounts) DriveAutoTrashPanel(normalized)
        if (status.isNotBlank()) Text(status)
    }
}
