package com.omnidev.workspace.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.omnidev.workspace.data.auth.GmailAccess
import com.omnidev.workspace.data.auth.GmailConsentOutcome
import com.omnidev.workspace.data.auth.GmailTrashPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun GmailAccessPanel() {
    val context = LocalContext.current
    val access = remember(context) { GmailAccess(context) }
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf(runCatching { access.accounts() }.getOrDefault(emptyMap())) }
    var email by rememberSaveable { mutableStateOf("") }
    var read by rememberSaveable { mutableStateOf(true) }
    var send by rememberSaveable { mutableStateOf(false) }
    var trash by rememberSaveable { mutableStateOf(false) }
    var restore by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    // Only the chosen email and scope identifiers survive recreation, never OAuth tokens.
    var pending by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var showBuildDetails by rememberSaveable { mutableStateOf(false) }
    val busy = working || pending != null

    suspend fun finish(selection: Pair<String, Set<String>>, result: AuthorizationResult) {
        withContext(Dispatchers.IO) { access.connect(selection.first, selection.second, result) }
        accounts = access.accounts()
        status = "Connected ${selection.first}."
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val saved = pending ?: return@rememberLauncherForActivityResult
        pending = null
        val selection = restoreGmailConsentSelection(saved)
        if (selection == null) {
            status = "The authorization selection could not be restored. Please authorize again."
            return@rememberLauncherForActivityResult
        }
        working = true
        scope.launch {
            try {
                val data = response.data
                val resultOk = response.resultCode == android.app.Activity.RESULT_OK
                val launchFailed = data?.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) == true
                if (launchFailed || data == null) {
                    status = checkNotNull(GmailConsentOutcome.issue(resultOk, data != null, launchFailed))
                } else {
                    // A non-OK activity result can still contain a Google error status. Decode it
                    // for diagnosis only; never register an account unless Android reports OK.
                    val result = access.authorization.getAuthorizationResultFromIntent(data)
                    val issue = GmailConsentOutcome.issue(resultOk, hasData = true)
                    if (issue != null) status = issue else finish(selection, result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiException) {
                status = GmailConsentOutcome.googleError(error.statusCode)
            } catch (_: Exception) {
                status = "Google did not confirm the selected account and permissions."
            } finally {
                working = false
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
        Row { Checkbox(trash, { trash = it }, enabled = !busy); Text("Move one message to Trash with approval") }
        Row { Checkbox(restore, { restore = it }, enabled = !busy); Text("Restore one message from Trash with approval") }
        Text("Google calls these Trash permissions Gmail modify. That Google permission is broader, but Omni only uses it for the options you enable. Every change requires approval. No permanent deletion.")
        Button(enabled = !busy && GmailAccess.validAddress(email.trim()) && (read || send || trash || restore), onClick = {
            val serviceStatus = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
            val serviceIssue = GmailConsentOutcome.playServicesIssue(serviceStatus)
            if (serviceIssue != null) {
                status = serviceIssue
                return@Button
            }
            val address = email.trim().lowercase(Locale.ROOT)
            val selected = buildSet {
                if (read) add(GmailAccess.READ)
                if (send) add(GmailAccess.SEND)
                if (trash) add(GmailTrashPolicy.Operation.TRASH.grant)
                if (restore) add(GmailTrashPolicy.Operation.RESTORE.grant)
            }
            val selection = address to selected
            working = true
            status = ""
            scope.launch {
                try {
                    val result = access.authorize(address, selected)
                    if (result.hasResolution()) {
                        val resolution = checkNotNull(result.pendingIntent)
                        pending = arrayListOf(selection.first).apply { addAll(selection.second.sorted()) }
                        consent.launch(IntentSenderRequest.Builder(resolution).build())
                    } else {
                        finish(selection, result)
                    }
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    pending = null
                    status = GmailConsentOutcome.googleError(16)
                } catch (error: ApiException) {
                    pending = null
                    status = GmailConsentOutcome.googleError(error.statusCode)
                } catch (_: Exception) {
                    pending = null
                    status = "Google authorization failed. Check Play services and this build's OAuth registration."
                } finally {
                    working = false
                }
            }
        }) { Text("Authorize with Google") }
        if (status.isNotBlank()) Text(status)
        TextButton(onClick = { showBuildDetails = !showBuildDetails }) {
            Text(if (showBuildDetails) "Hide OAuth build details" else "Show OAuth build details")
        }
        if (showBuildDetails) {
            val signatures = remember(context) { installedSignerSha1(context) }
            SelectionContainer {
                Column {
                    Text("Android package: ${context.packageName}")
                    Text("Signing SHA-1: ${signatures.joinToString(" / ").ifBlank { "Unavailable" }}")
                }
            }
        }
        for ((address, permissions) in accounts) {
            Text(address)
            Text(listOfNotNull("Read".takeIf { GmailAccess.READ in permissions },
                "Send".takeIf { GmailAccess.SEND in permissions },
                "Trash".takeIf { GmailTrashPolicy.Operation.TRASH.grant in permissions },
                "Restore".takeIf { GmailTrashPolicy.Operation.RESTORE.grant in permissions }).joinToString(" · "))
            TextButton(enabled = !busy, onClick = {
                email = address
                read = GmailAccess.READ in permissions
                send = GmailAccess.SEND in permissions
                trash = GmailTrashPolicy.Operation.TRASH.grant in permissions
                restore = GmailTrashPolicy.Operation.RESTORE.grant in permissions
                status = "Modify the selected permissions, then authorize with Google."
            }) { Text("Edit selected permissions") }
            GmailTrashPolicy.Operation.entries.filter { it.grant in permissions }.forEach { operation ->
                TextButton(enabled = !busy, onClick = {
                    working = true
                    scope.launch {
                        try {
                            val removed = withContext(Dispatchers.IO) { access.disableMutation(address, operation) }
                            if (removed) {
                                accounts = withContext(Dispatchers.IO) { access.accounts() }
                                if (email.trim().equals(address, true)) {
                                    if (operation == GmailTrashPolicy.Operation.TRASH) trash = false else restore = false
                                }
                                status = "Permission turned off in Omni. Other Gmail permissions were not changed."
                            } else status = "Could not turn off the permission. Try again."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            status = "Could not turn off the permission. Try again."
                        } finally { working = false }
                    }
                }) { Text(if (operation == GmailTrashPolicy.Operation.TRASH) "Turn off Trash" else "Turn off Restore") }
            }
            TextButton(enabled = !busy, onClick = {
                if (access.disconnect(address)) accounts = access.accounts()
                else status = "Could not disconnect this account from Omni."
            }) { Text("Disconnect from Omni") }
        }
    }
}

/** Installed APK signers only. No key or Google account data is exposed. */
@Suppress("DEPRECATION")
private fun installedSignerSha1(context: Context): List<String> = runCatching {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    val info = context.packageManager.getPackageInfo(context.packageName, flags)
    val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
    signers.orEmpty().map { GmailConsentOutcome.certificateSha1(it.toByteArray()) }.distinct()
}.getOrDefault(emptyList())

/** Validate restored non-token metadata before passing it to account verification. */
internal fun restoreGmailConsentSelection(saved: List<String>): Pair<String, Set<String>>? {
    val address = saved.firstOrNull()?.takeIf { GmailAccess.validAddress(it) } ?: return null
    val scopes = saved.drop(1)
    if (scopes.isEmpty() || scopes.size > 4 || scopes.distinct().size != scopes.size ||
        scopes.any { !GmailAccess.validLocalPermission(it) }) return null
    return address to scopes.toSet()
}
