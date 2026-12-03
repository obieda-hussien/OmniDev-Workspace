package com.omnidev.workspace.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.collectAsState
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
import com.omnidev.workspace.data.vault.FinanceVaultField
import com.omnidev.workspace.data.vault.FinanceVaultFields
import com.omnidev.workspace.data.vault.FinanceVaultRecord
import com.omnidev.workspace.data.vault.OmniVault
import com.omnidev.workspace.data.vault.VaultCardRequests
import com.omnidev.workspace.data.vault.VaultCardSelector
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
        TopAppBar(title = { Text("Personal records") },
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
        .setTitle("Unlock personal records")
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
    var number by remember { mutableStateOf("") }
    var holder by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var verificationCode by remember { mutableStateOf("") }
    var revealedFields by remember { mutableStateOf<List<FinanceVaultField>?>(null) }
    var entries by remember(kind) { mutableStateOf(emptyFields(kind)) }
    val savingCard = kind == FinanceVaultRecord.Kind.PAYMENT_CARD
    val card = FinanceCardDetails(number, holder.trim(), expiry, verificationCode)
    val fields = entries.mapNotNull { (label, value) ->
        if (value.isBlank()) null else FinanceVaultField(label.trim(), normalizeField(kind, label, value))
    }
    val valid = if (savingCard) card.isValid() && FinanceVaultRecord.isValid(issuer, number.takeLast(4))
        else FinanceVaultFields.validLabel(issuer) && FinanceVaultFields.valid(kind, fields) &&
            (kind != FinanceVaultRecord.Kind.CUSTOM || entries.none { it.first.isNotBlank() != it.second.isNotBlank() })
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<FinanceVaultRecord?>(null) }
    var secureFill by remember { mutableStateOf<Pair<FinanceVaultRecord, VaultCardSelector.Field>?>(null) }
    var chooseFill by remember { mutableStateOf<FinanceVaultRecord?>(null) }
    val pendingRequest by VaultCardRequests.queue.pending.collectAsState()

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
            message = "Could not access your personal records."
        } finally {
            busy = false
        }
    }

    LaunchedEffect(vault) { refresh() }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Personal records") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            pendingRequest?.let { request ->
                item {
                    val selector = request.selector
                    Text("Requested card field: ${selector.issuer} · •••• ${selector.lastFour}")
                    Text("Review only ${selector.field.label}. No value is sent to the agent.")
                    val matching = selector.match(records)
                    TextButton(enabled = !busy && matching != null, onClick = {
                        val approved = VaultCardRequests.queue.consumeFromLocalUi(request, SystemClock.elapsedRealtime())
                        if (approved == null || matching == null) {
                            message = "This request expired or could not be matched. Request it again."
                        } else {
                            busy = true
                            scope.launch {
                                try {
                                    revealedFields = withContext(Dispatchers.IO) {
                                        val selected = approved.match(vault.listFinanceRecords())
                                            ?: error("Card reference no longer unique")
                                        val cardDetails = vault.readFinanceCard(selected.id)
                                        val value = when (approved.field) {
                                            VaultCardSelector.Field.NUMBER -> cardDetails.number
                                            VaultCardSelector.Field.HOLDER -> cardDetails.holder
                                            VaultCardSelector.Field.EXPIRY -> cardDetails.expiry
                                            VaultCardSelector.Field.CVV -> cardDetails.verificationCode
                                        }
                                        listOf(FinanceVaultField(approved.field.label, value))
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    message = "Could not securely open the requested field."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }) { Text("Review selected field") }
                    TextButton(enabled = !busy && matching != null, onClick = {
                        val approved = VaultCardRequests.queue.consumeFromLocalUi(request, SystemClock.elapsedRealtime())
                        if (approved == null || matching == null) message = "Request expired or no unique card."
                        else secureFill = matching to approved.field
                    }) { Text("Open secure checkout") }
                    if (!busy && matching == null) Text("No unique matching full card. Review your records manually.")
                    TextButton(onClick = { VaultCardRequests.queue.cancelFromLocalUi(request) }) { Text("Dismiss request") }
                }
            }
            item {
                FinanceVaultRecord.Kind.entries.chunked(2).forEach { options ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.forEach { option ->
                            FilterChip(selected = kind == option, onClick = {
                                kind = option
                                issuer = ""
                                number = ""
                                holder = ""
                                expiry = ""
                                verificationCode = ""
                            }, label = { Text(option.label) }, enabled = !busy)
                        }
                    }
                }
                val label = if (savingCard || kind == FinanceVaultRecord.Kind.BANK_ACCOUNT) "Issuer name" else "Record label"
                OutlinedTextField(issuer, { if (it.length <= 60) issuer = it }, label = { Text(label) },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                if (savingCard) {
                    OutlinedTextField(number, { if (it.length <= 19 && it.all { ch -> ch in '0'..'9' }) number = it },
                        label = { Text("Card number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(holder, { if (it.length <= 100) holder = it }, label = { Text("Cardholder name") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(expiry, { if (it.length <= 5) expiry = it }, label = { Text("Expiry (MM/YY)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(verificationCode, { if (it.length <= 4 && it.all { ch -> ch in '0'..'9' }) verificationCode = it },
                        label = { Text("Security code") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth())
                } else {
                    val custom = kind == FinanceVaultRecord.Kind.CUSTOM
                    entries.forEachIndexed { index, (name, value) ->
                        if (custom) {
                            OutlinedTextField(name, { text ->
                                entries = entries.toMutableList().apply {
                                    set(index, text.take(FinanceVaultFields.MAX_NAME) to value)
                                }
                            }, label = { Text("Field name") }, singleLine = true, enabled = !busy,
                                modifier = Modifier.fillMaxWidth())
                        }
                        OutlinedTextField(value, { text ->
                            entries = entries.toMutableList().apply {
                                set(index, name to text.take(FinanceVaultFields.MAX_VALUE))
                            }
                        }, label = { Text(if (custom) "Value" else name) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
                            modifier = Modifier.fillMaxWidth())
                    }
                    if (custom && entries.size < FinanceVaultFields.MAX_FIELDS) {
                        TextButton(enabled = !busy, onClick = { entries = entries + ("" to "") }) { Text("Add field") }
                    }
                }
                Button(enabled = !busy && valid, onClick = {
                    val recordIssuer = issuer
                    val recordKind = kind
                    busy = true
                    scope.launch {
                        refresh {
                            if (savingCard) vault.storeFinanceCard(recordIssuer, card)
                            else vault.storeFinanceFields(recordIssuer, recordKind, fields)
                        }
                        if (message.isBlank()) {
                            issuer = ""
                            number = ""
                            holder = ""
                            expiry = ""
                            verificationCode = ""
                            entries = emptyFields(recordKind)
                        }
                    }
                }) { Text("Save record") }
                if (message.isNotBlank()) Text(message)
            }
            items(records, key = { it.id }) { record ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val suffix = record.lastFour.takeIf { it.isNotEmpty() }?.let { " · •••• $it" }.orEmpty()
                    Text("${record.issuer} · ${record.kind.label}$suffix", Modifier.weight(1f))
                    if (record.hasCardDetails || record.hasFields) {
                        TextButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    revealedFields = withContext(Dispatchers.IO) {
                                        if (record.hasCardDetails) vault.readFinanceCard(record.id).run {
                                            listOf(FinanceVaultField("Cardholder", holder), FinanceVaultField("Card number", number),
                                                FinanceVaultField("Expiry", expiry), FinanceVaultField("Security code", verificationCode))
                                        } else vault.readFinanceFields(record.id)
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    message = "Could not open this record."
                                } finally {
                                    busy = false
                                }
                            }
                        }) { Text("Show") }
                    }
                    if (record.hasCardDetails) TextButton(onClick = { chooseFill = record }, enabled = !busy) { Text("Fill") }
                    TextButton(onClick = { deleting = record }, enabled = !busy) { Text("Delete") }
                }
            }
        }
    }
    chooseFill?.let { record ->
        AlertDialog(onDismissRequest = { chooseFill = null },
            title = { Text("Choose a card field") },
            text = {
                Column {
                    VaultCardSelector.Field.entries.forEach { field ->
                        TextButton(onClick = {
                            chooseFill = null
                            secureFill = record to field
                        }) { Text(field.label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseFill = null }) { Text("Cancel") } })
    }
    secureFill?.let { (record, field) ->
        VaultSecureFillDialog(vault, record, field, onClose = { secureFill = null })
    }
    revealedFields?.let { details ->
        AlertDialog(onDismissRequest = { revealedFields = null }, title = { Text("Record details") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    details.forEach { field ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(field.name)
                                Text(field.value, Modifier.clearAndSetSemantics {})
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { revealedFields = null }) { Text("Close") } })
    }
    deleting?.let { record ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this record?") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    busy = true
                    scope.launch { refresh { vault.delete(record.id) } }
                }) { Text("Delete") }
            }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}


private fun emptyFields(kind: FinanceVaultRecord.Kind): List<Pair<String, String>> = when (kind) {
    FinanceVaultRecord.Kind.BANK_ACCOUNT -> listOf("Account holder", "Account number", "IBAN", "SWIFT / BIC").map { it to "" }
    FinanceVaultRecord.Kind.ADDRESS -> listOf("Address line 1", "Address line 2", "City", "Postal code", "Country").map { it to "" }
    FinanceVaultRecord.Kind.CUSTOM -> listOf("" to "")
    FinanceVaultRecord.Kind.PAYMENT_CARD -> emptyList()
}

private fun normalizeField(kind: FinanceVaultRecord.Kind, label: String, value: String): String =
    if (kind == FinanceVaultRecord.Kind.BANK_ACCOUNT && label in setOf("Account number", "IBAN", "SWIFT / BIC"))
        value.filterNot(Char::isWhitespace).uppercase(java.util.Locale.ROOT) else value.trim()

