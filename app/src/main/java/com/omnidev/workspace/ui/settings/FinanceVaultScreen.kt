package com.omnidev.workspace.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omnidev.workspace.data.admin.CredentialInputGate
import com.omnidev.workspace.data.accessibility.AccessibilityStateManager
import com.omnidev.workspace.data.accessibility.SemanticUITool
import com.omnidev.workspace.data.assistant.AssistantRuntime
import com.omnidev.workspace.data.vault.FinanceCardDetails
import com.omnidev.workspace.data.vault.FinanceVaultRecord
import com.omnidev.workspace.data.vault.OmniVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FinanceVaultScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var unlocked by remember(activity) { mutableStateOf(false) }
    var protectedInput by remember(activity) { mutableStateOf(false) }
    var request by remember(activity) { mutableStateOf<CancellationSignal?>(null) }
    var feedback by remember(activity) { mutableStateOf("") }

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
            if (event == Lifecycle.Event.ON_STOP) {
                unlocked = false
                val interrupted = request
                request = null
                interrupted?.cancel()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            val interrupted = request
            request = null
            interrupted?.cancel()
            if (!alreadySecure) window?.clearFlags(flag)
            if (ownsGate) {
                AccessibilityStateManager.updateRootNode(null)
                SemanticUITool.clearSnapshot()
                AssistantRuntime.get(context).clearScreen()
                CredentialInputGate.release()
            }
        }
    }

    BackHandler(onBack = onBack)
    if (unlocked && protectedInput) {
        FinanceVaultRecords(onBack)
        return
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Bank accounts and cards") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
    }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (Build.VERSION.SDK_INT >= 30 && activity != null) {
                Text("Unlock with a supported biometric or your device screen lock.")
                Button(enabled = request == null && protectedInput, onClick = {
                    val signal = CancellationSignal()
                    request = signal
                    feedback = ""
                    try {
                        authenticateFinanceVault(activity, signal) { authorized, message ->
                            if (request === signal) {
                                request = null
                                unlocked = authorized && protectedInput && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                                feedback = if (authorized && !unlocked) "Unlock again while the app is open." else message
                            }
                        }
                    } catch (_: IllegalStateException) {
                        request = null
                        feedback = "Device authentication is unavailable."
                    } catch (_: SecurityException) {
                        request = null
                        feedback = "Device authentication is unavailable."
                    }
                }) { Text("Unlock") }
                if (!protectedInput) Text("Another protected input session is active. Close and reopen personal records.")
                if (feedback.isNotBlank()) Text(feedback)
            } else {
                Text("Personal records require Android 11 or later.")
            }
        }
    }
}

@RequiresApi(30)
private fun authenticateFinanceVault(
    context: Context,
    signal: CancellationSignal,
    onResult: (Boolean, String) -> Unit
) {
    BiometricPrompt.Builder(context)
        .setTitle("Unlock financial vault")
        .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        .build()
        .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true, "")
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                onResult(false, "Unlock did not finish. Check your device screen lock and try again.")
        })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FinanceVaultRecords(onBack: () -> Unit) {
    val context = LocalContext.current
    val vault = remember(context) { OmniVault.finance(context) }
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf(emptyList<FinanceVaultRecord>()) }
    var kind by remember { mutableStateOf(FinanceVaultRecord.Kind.BANK_ACCOUNT) }
    var issuer by remember { mutableStateOf("") }
    var lastFour by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var holder by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var verificationCode by remember { mutableStateOf("") }
    var revealedCard by remember { mutableStateOf<FinanceCardDetails?>(null) }
    val savingCard = kind == FinanceVaultRecord.Kind.PAYMENT_CARD
    val card = FinanceCardDetails(number, holder.trim(), expiry, verificationCode)
    val valid = if (savingCard) card.isValid() && FinanceVaultRecord.isValid(issuer, number.takeLast(4))
        else FinanceVaultRecord.isValid(issuer, lastFour)
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<FinanceVaultRecord?>(null) }

    suspend fun refresh(change: () -> Unit = {}) {
        busy = true
        message = ""
        try {
            records = withContext(Dispatchers.IO) {
                change()
                vault.listFinanceRecords()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = "Could not access your financial records."
        } finally {
            busy = false
        }
    }

    LaunchedEffect(vault) { refresh() }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Bank accounts and cards") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Encrypted on this device. Card details are visible only in this unlocked vault.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FinanceVaultRecord.Kind.entries.forEach { option ->
                        FilterChip(selected = kind == option, onClick = { kind = option },
                            label = { Text(option.label) }, enabled = !busy)
                    }
                }
                OutlinedTextField(issuer, { if (it.length <= 60) issuer = it }, label = { Text("Issuer name") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                if (savingCard) {
                    OutlinedTextField(number, { if (it.length <= 19 && it.all { ch -> ch in '0'..'9' }) number = it },
                        label = { Text("Card number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(holder, { if (it.length <= 100) holder = it }, label = { Text("Cardholder name") },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(expiry, { if (it.length <= 5) expiry = it }, label = { Text("Expiry (MM/YY)") },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(verificationCode, { if (it.length <= 4 && it.all { ch -> ch in '0'..'9' }) verificationCode = it },
                        label = { Text("Security code") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(lastFour, { value ->
                        if (value.length <= 4 && value.all { it in '0'..'9' }) lastFour = value
                    }, label = { Text("Last four digits") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                }
                Button(enabled = !busy && valid, onClick = {
                    val recordIssuer = issuer
                    val recordKind = kind
                    val recordSuffix = lastFour
                    issuer = ""
                    lastFour = ""
                    number = ""
                    holder = ""
                    expiry = ""
                    verificationCode = ""
                    busy = true
                    scope.launch {
                        refresh {
                            if (savingCard) vault.storeFinanceCard(recordIssuer, card)
                            else vault.storeFinanceRecord(recordIssuer, recordKind, recordSuffix)
                        }
                    }
                }) { Text(if (savingCard) "Save card" else "Save reference") }
                if (message.isNotBlank()) Text(message)
            }
            items(records, key = { it.id }) { record ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${record.issuer} · ${record.kind.label} · •••• ${record.lastFour}", Modifier.weight(1f))
                    if (record.hasCardDetails) {
                        TextButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    revealedCard = withContext(Dispatchers.IO) { vault.readFinanceCard(record.id) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    message = "Could not open this card."
                                } finally {
                                    busy = false
                                }
                            }
                        }) { Text("Show") }
                    }
                    TextButton(onClick = { deleting = record }, enabled = !busy) { Text("Delete") }
                }
            }
        }
    }
    revealedCard?.let { details ->
        AlertDialog(onDismissRequest = { revealedCard = null }, title = { Text("Card details") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            text = {
                Column(modifier = Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(details.holder)
                    Text(details.number)
                    Text("Expiry ${details.expiry}")
                    Text("Security code ${details.verificationCode}")
                }
            },
            confirmButton = { TextButton(onClick = { revealedCard = null }) { Text("Close") } })
    }
    deleting?.let { record ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete financial reference?") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    busy = true
                    scope.launch { refresh { vault.delete(record.id) } }
                }) { Text("Delete") }
            }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}
