package com.omnidev.workspace.ui.settings

import android.os.SystemClock
import android.os.Build
import android.os.CancellationSignal
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricPrompt
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebStorageCompat
import com.omnidev.workspace.data.admin.CredentialInputGate
import com.omnidev.workspace.data.vault.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import org.json.JSONObject
import java.util.UUID

/**
 * Human-operated checkout, deliberately outside HeadlessBrowserManager.
 * No tool catalog, agent JS bridge, clipboard, or reusable consent token.
 */
@Composable
internal fun VaultSecureFillDialog(
    vault: OmniVault,
    record: FinanceVaultRecord,
    initialField: VaultCardSelector.Field,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { "omnidev_vault_" + UUID.randomUUID() }
    var view by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf("") }
    var loadedUrl by remember { mutableStateOf("") }
    var allowedOrigin by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableStateOf(0L) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var field by remember(initialField) { mutableStateOf(initialField) }
    var status by remember { mutableStateOf("Enter the merchant HTTPS address.") }

    DisposableEffect(session) {
        var created: WebView? = null
        var privateCookies: android.webkit.CookieManager? = null
        var privateStorage: android.webkit.WebStorage? = null
        if (CredentialInputGate.entering && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            try {
                // The vault gate allows only one protected surface at a time.
                val store = ProfileStore.getInstance()
                store.allProfileNames.filter { it.startsWith("omnidev_vault_") }.forEach { name ->
                    runCatching { store.deleteProfile(name) }
                }
                val browser = WebView(context)
                created = browser
                WebViewCompat.setProfile(browser, session)
                val profile = WebViewCompat.getProfile(browser)
                val cookies = profile.cookieManager
                privateCookies = cookies
                privateStorage = profile.webStorage
                WebView.setWebContentsDebuggingEnabled(false)
                if (Build.VERSION.SDK_INT >= 26) browser.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                cookies.setAcceptCookie(true)
                cookies.setAcceptThirdPartyCookies(browser, false)
                browser.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    if (android.os.Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
                }
                browser.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame && VaultAccessPolicy.canonicalOrigin(request.url.toString()) != allowedOrigin

                    override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        revision++
                        loading = true
                        loadedUrl = ""
                        if (VaultAccessPolicy.canonicalOrigin(url.orEmpty()) != allowedOrigin) v?.stopLoading()
                    }

                    override fun onPageFinished(v: WebView?, url: String?) {
                        loadedUrl = url.orEmpty().takeIf { v?.url == it && VaultAccessPolicy.canonicalOrigin(it) == allowedOrigin }.orEmpty()
                        loading = false
                    }

                    override fun onRenderProcessGone(v: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                        v ?: return false
                        revision++
                        loadedUrl = ""
                        view = null
                        status = "Secure renderer stopped. Close this checkout and reopen it."
                        (v.parent as? android.view.ViewGroup)?.removeView(v)
                        v.destroy()
                        if (created === v) created = null
                        return true
                    }
                }
                view = browser
            } catch (_: Exception) {
                status = "An isolated browser could not be opened. No credential was released."
            }
        } else {
            status = "Isolated WebView profiles are unavailable. Update Android System WebView."
        }
        onDispose {
            view = null
            created?.let { browser ->
                runCatching {
                    (browser.parent as? android.view.ViewGroup)?.removeView(browser)
                    browser.stopLoading()
                    browser.destroy()
                }
            }
            // Profile deletion may be deferred by the WebView provider until the
            // next process. Clear its browsing data and cookies independently.
            runCatching { privateCookies?.removeAllCookies(null) }
            runCatching {
                privateStorage?.let { storage ->
                    WebStorageCompat.deleteBrowsingData(storage) {
                        runCatching { ProfileStore.getInstance().deleteProfile(session) }
                    }
                }
            }
            runCatching { ProfileStore.getInstance().deleteProfile(session) }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(
        usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn
    )) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Secure checkout", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose) { Text("Close") }
                }
                Text("${record.issuer} · •••• ${record.lastFour}")
                VaultCardSelector.Field.entries.chunked(2).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEach { option ->
                            FilterChip(selected = option == field, enabled = !busy, onClick = {
                                field = option
                                status = "Focus the matching payment input before approving."
                            }, label = { Text(option.label) })
                        }
                    }
                }
                OutlinedTextField(address, { address = it.take(2048) }, singleLine = true,
                    label = { Text("Merchant HTTPS URL") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Button(enabled = !busy && view != null && VaultAccessPolicy.canonicalOrigin(address) != null,
                    onClick = {
                        val url = address.trim()
                        allowedOrigin = VaultAccessPolicy.canonicalOrigin(url)
                        loadedUrl = ""
                        view?.loadUrl(url)
                        status = "Focus the matching payment input on the merchant page."
                    }) { Text("Open merchant") }
                Text(allowedOrigin.orEmpty(), style = MaterialTheme.typography.labelMedium)
                Text(status, style = MaterialTheme.typography.bodySmall)
                val browser = view
                if (browser != null) {
                    AndroidView(factory = { browser }, modifier = Modifier.weight(1f).fillMaxWidth())
                } else Spacer(Modifier.weight(1f))
                Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && !loading && browser != null && loadedUrl.isNotBlank(),
                    onClick = {
                        val current = browser ?: return@Button
                        val approvedField = field
                        val target = VaultFillPolicy.target(loadedUrl, "$session:$revision", approvedField) ?: return@Button
                        busy = true
                        scope.launch {
                            var grant: VaultFillPolicy.Grant? = null
                            try {
                                if (!authorizeVaultFill(context)) {
                                    status = "Authentication canceled or unavailable. Nothing was filled."
                                    return@launch
                                }
                                if (!CredentialInputGate.entering || view !== current || loading ||
                                    VaultFillPolicy.target(current.url.orEmpty(), "$session:$revision", approvedField) != target) {
                                    status = "Page changed during authentication. Approve again."
                                    return@launch
                                }
                                val approvedGrant = VaultFillPolicy.Grant(target, SystemClock.elapsedRealtime())
                                grant = approvedGrant
                                val secret = withContext(Dispatchers.IO) {
                                    val card = vault.readFinanceCard(record.id)
                                    check(card.number.takeLast(4) == record.lastFour)
                                    when (approvedField) {
                                        VaultCardSelector.Field.NUMBER -> card.number
                                        VaultCardSelector.Field.HOLDER -> card.holder
                                        VaultCardSelector.Field.EXPIRY -> card.expiry
                                        VaultCardSelector.Field.CVV -> card.verificationCode
                                    }
                                }
                                val actual = VaultFillPolicy.target(current.url.orEmpty(), "$session:$revision", approvedField)
                                if (!CredentialInputGate.entering || view !== current || loading || actual == null ||
                                    !approvedGrant.consume(actual, SystemClock.elapsedRealtime())) {
                                    status = "Page or approval changed. Nothing was filled."
                                } else {
                                    // Only the focused top-document input with a matching standard HTML
                                    // autocomplete token may receive the field. Never submit a form.
                                    val script = """(function(){
                                      if(location.href!==${JSONObject.quote(target.documentUrl)} || location.origin!==${JSONObject.quote(target.origin)})return false;
                                      var e=document.activeElement;
                                      if(!e || e.tagName!=='INPUT' || e.disabled || e.readOnly || e.ownerDocument!==document)return false;
                                      if((e.autocomplete||'').toLowerCase().split(/\\s+/).indexOf(${JSONObject.quote(VaultFillPolicy.autocomplete(approvedField))})<0)return false;
                                      var setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;
                                      setter.call(e,${JSONObject.quote(secret)});
                                      e.dispatchEvent(new Event('input',{bubbles:true}));
                                      e.dispatchEvent(new Event('change',{bubbles:true}));
                                      return true;
                                    })()"""
                                    val result = withTimeoutOrNull(5_000L) {
                                        suspendCancellableCoroutine<String?> { continuation ->
                                            current.evaluateJavascript(script) { value ->
                                                if (continuation.isActive) continuation.resume(value)
                                            }
                                        }
                                    }
                                    status = when (result) {
                                        "true" -> "Field filled locally. Review the page and submit yourself."
                                        "false" -> "Field was not filled. Focus the matching payment field."
                                        else -> "Fill could not be verified. Inspect the field yourself before retrying."
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                status = "Secure fill failed. No credential was returned to the agent."
                            } finally {
                                grant?.revoke()
                                busy = false
                            }
                        }
                    }) { Text("Authenticate & fill ${field.label}") }
            }
        }
    }
}

/** Fresh native device authentication before reading each selected field. */
private suspend fun authorizeVaultFill(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 30) return false
    val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull() ?: return false
    if (activity.isFinishing || activity.isDestroyed) return false
    return withTimeoutOrNull(60_000L) {
        suspendCancellableCoroutine<Boolean> { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            try {
                BiometricPrompt.Builder(activity)
                    .setTitle("Approve one secure card field")
                    .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                    .build()
                    .authenticate(cancellation, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (continuation.isActive) continuation.resume(true)
                        }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    })
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(false)
            }
        }
    } == true
}
