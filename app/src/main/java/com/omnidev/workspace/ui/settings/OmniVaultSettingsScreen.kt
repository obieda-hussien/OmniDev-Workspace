package com.omnidev.workspace.ui.settings

import android.app.Activity
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.admin.CredentialInputGate
import com.omnidev.workspace.data.accessibility.AccessibilityStateManager
import com.omnidev.workspace.data.accessibility.SemanticUITool
import com.omnidev.workspace.data.assistant.AssistantRuntime
import com.omnidev.workspace.data.vault.OmniVault
import com.omnidev.workspace.data.vault.VaultAccessPolicy

/** Trusted local settings surface: never expose secrets to agent tools or logs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniVaultSettingsScreen(onNavigateBack: () -> Unit, initialSite: String? = null, initialPersonalRecords: Boolean = false) {
    var showFinance by remember(initialPersonalRecords) { mutableStateOf(initialPersonalRecords) }
    var password by remember { mutableStateOf("") }
    if (showFinance) {
        FinanceVaultScreen { if (initialPersonalRecords) onNavigateBack() else showFinance = false }
        return
    }
    val context = LocalContext.current
    val vault = remember(context) { OmniVault(context) }
    var site by remember(initialSite) { mutableStateOf(initialSite?.let(VaultAccessPolicy::canonicalOrigin).orEmpty()) }
    var protectedInput by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("") }
    var references by remember { mutableStateOf(vault.listReferences()) }
    var message by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<OmniVault.Reference?>(null) }

    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(activity, lifecycle) {
        val ownsGate = CredentialInputGate.acquire()
        protectedInput = ownsGate
        if (ownsGate) {
            AccessibilityStateManager.updateRootNode(null)
            SemanticUITool.clearSnapshot()
            AssistantRuntime.get(context).clearScreen()
        }
        val window = activity?.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = (window?.attributes?.flags ?: 0) and flag != 0
        window?.addFlags(flag)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) password = ""
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            password = ""
            if (!alreadySecure) window?.clearFlags(flag)
            if (ownsGate) {
                AccessibilityStateManager.updateRootNode(null)
                SemanticUITool.clearSnapshot()
                AssistantRuntime.get(context).clearScreen()
                CredentialInputGate.release()
            }
        }
    }

    if (!protectedInput) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Protected credential session is unavailable. Close and reopen OmniVault.")
            TextButton(onClick = onNavigateBack) { Text("Back") }
        }
        return
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("OmniVault") },
            navigationIcon = { TextButton(onClick = onNavigateBack) { Text("Back") } })
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Encrypted credentials", style = MaterialTheme.typography.titleMedium)
                Text("Stored on this device only. Agents cannot read passwords. Automatic login is disabled.")
                TextButton(onClick = {
                    password = ""
                    showFinance = true
                }) { Text("Bank accounts, cards, addresses, and custom records") }
            }
            item {
                OutlinedTextField(site, { site = it.take(240) },
                    label = { Text("HTTPS site") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                OutlinedTextField(label, { label = it.take(96) },
                    label = { Text("Account label") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                OutlinedTextField(password, { input ->
                    if (input.length > OmniVault.MAX_CREDENTIAL_CHARS) {
                        password = ""
                        message = "Password is too long. Enter up to ${OmniVault.MAX_CREDENTIAL_CHARS} characters."
                    } else {
                        password = input
                        message = ""
                    }
                },
                    label = { Text("Password or secret") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
                Button(
                    enabled = VaultAccessPolicy.canonicalOrigin(site) != null &&
                        label.isNotBlank() && password.isNotEmpty(),
                    onClick = {
                        val borrowed = password.toCharArray()
                        try {
                            vault.storeFromUserInput(label, site, borrowed)
                            site = ""
                            label = ""
                            password = ""
                            references = vault.listReferences()
                            message = "Credential encrypted on device."
                        } catch (_: Exception) {
                            password = ""
                            message = "Could not securely save this credential."
                        } finally {
                            borrowed.fill('\u0000')
                        }
                    }
                ) { Text("Save securely") }
            }
            if (message.isNotBlank()) item { Text(message) }
            item { Text("Saved accounts", style = MaterialTheme.typography.titleMedium) }
            items(references, key = { it.id }) { reference ->
                Row(modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(reference.label)
                        Text(reference.origin, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { pendingDelete = reference }) { Text("Delete") }
                }
            }
        }
    }

    pendingDelete?.let { reference ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete saved credential?") },
            text = { Text("This permanently removes the encrypted entry from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val deleted = vault.delete(reference.id)
                        references = vault.listReferences()
                        message = if (deleted) "Credential deleted." else "Credential not found."
                    } catch (_: Exception) {
                        message = "Could not delete credential."
                    }
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}
