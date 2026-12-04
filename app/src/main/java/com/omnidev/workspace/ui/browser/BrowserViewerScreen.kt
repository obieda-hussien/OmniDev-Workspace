package com.omnidev.workspace.ui.browser

import android.webkit.WebView
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnidev.workspace.ui.lifecycle.rememberHostResumed
import com.omnidev.workspace.data.tools.BrowserAlerts
import com.omnidev.workspace.data.tools.PasswordAutofillTarget
import com.omnidev.workspace.data.vault.VaultAccessPolicy
import com.omnidev.workspace.ui.motion.OmniAnimatedVisibility as AnimatedVisibility
import com.omnidev.workspace.ui.motion.OmniIconButton

// Use the same Material theme as settings and chat, including light mode.
private val BrowserBg: Color
    @Composable get() = MaterialTheme.colorScheme.background
private val BrowserBgLight: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceVariant
private val BrowserGreen: Color
    @Composable get() = MaterialTheme.colorScheme.primary
private val BrowserCyan: Color
    @Composable get() = MaterialTheme.colorScheme.primary
private val BrowserRed: Color
    @Composable get() = MaterialTheme.colorScheme.error
private val BrowserGray: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val BrowserYellow: Color
    @Composable get() = MaterialTheme.colorScheme.tertiary
private val IncognitoBg: Color
    @Composable get() = MaterialTheme.colorScheme.tertiaryContainer
private val IncognitoAccent: Color
    @Composable get() = MaterialTheme.colorScheme.onTertiaryContainer

/**
 * Full-screen browser viewer that lets the user inspect and control the agent's
 * headless WebView sessions in real time.
 *
 * Features:
 *  - Session tab bar — switch between open sessions or create a new one
 *  - Embedded WebView — shows the actual live page the agent is visiting
 *  - Address bar with Back / Forward / Reload controls
 *  - "🤖 LIVE" badge when the agent is actively loading a page
 *  - Collapsible Cookie Manager panel (list, add, clear cookies)
 *  - Session actions: new session, close current session, clear localStorage
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserViewerScreen(
    viewModel: BrowserViewerViewModel,
    onNavigateBack: () -> Unit,
    onOpenVault: (String?) -> Unit = {},
    onOpenPersonalRecords: () -> Unit = {}
) {
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val browserError by viewModel.browserError.collectAsStateWithLifecycle()
    val browserHostResumed = rememberHostResumed()
    data class SecureSignInRequest(val id: String, val url: String, val isPrivate: Boolean)
    var pendingSecureSignIn by remember { mutableStateOf<SecureSignInRequest?>(null) }
    var autofillHelp by remember { mutableStateOf(false) }
    var pendingAutofill by remember { mutableStateOf<Pair<String, String>?>(null) }
    var adBlockHelp by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var notificationHelp by remember { mutableStateOf(false) }
    LaunchedEffect(browserHostResumed) {
        if (!browserHostResumed) {
            autofillHelp = false
            pendingSecureSignIn = null
            pendingAutofill = null
            adBlockHelp = false
            showMenu = false
            notificationHelp = false
        }
    }
    if (browserHostResumed && browserError != null) {
        AlertDialog(onDismissRequest = { viewModel.clearBrowserError() },
            title = { Text("Browser") }, text = { Text(browserError.orEmpty()) },
            confirmButton = { TextButton(onClick = { viewModel.clearBrowserError() }) { Text("OK") } })
    }
    if (browserHostResumed && autofillHelp) {
        AlertDialog(
            onDismissRequest = { autofillHelp = false },
            title = { Text("Passwords") },
            text = {
                Text(
                    "Enable Android Password Manager from the Autofill settings. It can suggest site accounts " +
                        "and save sign-ins with your approval. Incognito tabs never save or suggest passwords."
                )
            },
            confirmButton = {
                TextButton(onClick = { autofillHelp = false }) { Text("OK") }
            }
        )
    }
    if (browserHostResumed && adBlockHelp) {
        AlertDialog(
            onDismissRequest = { adBlockHelp = false },
            title = { Text("Ad blocker") },
            text = { Text("Reload manually to apply the setting. The exception only lasts for this tab and hostname. TLS, Safe Browsing and permission checks remain enabled.") },
            confirmButton = { TextButton(onClick = { adBlockHelp = false }) { Text("OK") } }
        )
    }
    val activeSession = sessions.firstOrNull { it.isActive } ?: sessions.firstOrNull()
    val windowInfo = LocalWindowInfo.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentAutofillTarget = activeSession?.takeUnless { it.isIncognito }?.let { it.id to it.currentUrl }
    LaunchedEffect(pendingAutofill, currentAutofillTarget, showMenu, browserHostResumed, windowInfo, lifecycle) {
        val request = pendingAutofill ?: return@LaunchedEffect
        if (showMenu || !browserHostResumed || request != currentAutofillTarget) {
            pendingAutofill = null
            return@LaunchedEffect
        }
        // The popup keeps window focus through its exit animation.
        val focused = PasswordAutofillTarget.awaitWindowFocus(snapshotFlow { windowInfo.isWindowFocused })
        if (pendingAutofill != request || showMenu) return@LaunchedEffect
        pendingAutofill = null
        if (focused && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !viewModel.requestPasswordAutofill(request.first, request.second)
        ) autofillHelp = true
    }

    // Pass the Activity context to the manager on every composition so that
    // WebViews created for new sessions use it for hardware-accelerated rendering.
    // Also trigger a refresh of any existing sessions that were created
    // before the Activity context was available (e.g., by the background agent).
    val ctx = LocalContext.current
    if (browserHostResumed) pendingSecureSignIn?.let { request ->
        val origin = SecureSignInTarget.originOnly(request.url).orEmpty()
        AlertDialog(
            onDismissRequest = { pendingSecureSignIn = null },
            title = { Text(if (request.isPrivate) "Continue sign-in privately" else "Continue secure sign-in") },
            text = {
                Text("Open $origin in your browser for Passkey, fingerprint or device unlock, or the website’s two-step verification. " +
                    "No passwords, codes, cookies or current sign-in step are copied. Sign in again from the site." +
                    if (request.isPrivate) " This only opens if the browser confirms private tab support." else "")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingSecureSignIn = null
                    val current = viewModel.sessions.value.firstOrNull { it.isActive } ?: viewModel.sessions.value.firstOrNull()
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                        current == null || current.id != request.id || current.currentUrl != request.url ||
                        current.isIncognito != request.isPrivate || current.isLoading
                    ) {
                        android.widget.Toast.makeText(ctx, "The page changed. Open secure sign-in again.", android.widget.Toast.LENGTH_SHORT).show()
                    } else if (!BrowserRuntimeOptimizer.openInSecureBrowser(ctx, request.url, request.isPrivate)) {
                        android.widget.Toast.makeText(ctx,
                            if (request.isPrivate) "Private sign-in isn’t supported by this browser. No regular tab was opened."
                            else "No compatible secure browser available.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }) { Text("Open browser") }
            },
            dismissButton = { TextButton(onClick = { pendingSecureSignIn = null }) { Text("Cancel") } }
        )
    }
    var alertsEnabled by remember(ctx) { mutableStateOf(BrowserAlerts.enabled(ctx)) }
    val siteView = activeSession?.let { viewModel.getWebView(it.id) }
    val siteOrigin = activeSession?.takeUnless { it.isIncognito }?.currentUrl?.let(VaultAccessPolicy::canonicalOrigin)
    var siteAlertsEnabled by remember(siteView, siteOrigin, browserHostResumed) { mutableStateOf(false) }
    var confirmSiteAlerts by remember(siteView, siteOrigin, browserHostResumed) { mutableStateOf(false) }
    DisposableEffect(siteView, siteOrigin, browserHostResumed) {
        onDispose { siteView?.let(BrowserSiteNotifications::disable) }
    }
    if (browserHostResumed && confirmSiteAlerts && siteOrigin != null) {
        AlertDialog(onDismissRequest = { confirmSiteAlerts = false },
            title = { Text("Allow website activity alerts?") },
            text = { Text("Allow $siteOrigin to request generic notifications while this tab is visible. This requires site integration and is not background Web Push.") },
            confirmButton = { TextButton(onClick = {
                confirmSiteAlerts = false
                val session = activeSession
                val view = siteView
                siteAlertsEnabled = session != null && view != null &&
                    BrowserSiteNotifications.enableFromUser(view, session.currentUrl, session.isIncognito)
                android.widget.Toast.makeText(ctx,
                    if (siteAlertsEnabled) "Reload this tab to activate site integration." else "Site alerts unavailable.",
                    android.widget.Toast.LENGTH_LONG).show()
            }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { confirmSiteAlerts = false }) { Text("Cancel") } })
    }
    if (browserHostResumed && notificationHelp) {
        AlertDialog(onDismissRequest = { notificationHelp = false },
            title = { Text("Browser notifications") },
            text = { Text("Omni can notify you about agent navigation. Websites cannot subscribe to standard background Web Push inside Android WebView. Use a supported external browser for site subscriptions. Private navigation does not generate activity receipts.") },
            confirmButton = { TextButton(onClick = {
                notificationHelp = false
                runCatching {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                }
            }) { Text("Android settings") } },
            dismissButton = { TextButton(onClick = { notificationHelp = false }) { Text("Close") } })
    }

    // Refresh on viewer/context changes, new tabs or active-tab switches.
    // Title/URL/loading updates do not require reattaching every WebView or persisting tabs again.
    val sessionStructure = remember(sessions) { sessions.map { it.id to it.isActive } }
    LaunchedEffect(viewModel, ctx, sessionStructure) {
        viewModel.updateActivityContext(ctx)
        viewModel.refreshWebViewsForDisplay()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (activeSession?.isIncognito == true) "Private browser" else "Browser",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (activeSession != null) {
                            Text(
                                activeSession.title.ifBlank { activeSession.currentUrl.ifBlank { "No page loaded" } },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    OmniIconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    OmniIconButton(onClick = {
                        pendingAutofill = null
                        showMenu = true
                    }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Browser menu")
                    }
                    DropdownMenu(expanded = showMenu && browserHostResumed, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(text = { Text("New tab") }, onClick = {
                            showMenu = false; viewModel.newSession()
                        })
                        DropdownMenuItem(text = { Text("New private tab") }, onClick = {
                            showMenu = false; viewModel.newIncognitoSession()
                        })
                        DropdownMenuItem(text = { Text("OmniVault") }, onClick = {
                            showMenu = false
                            onOpenVault(activeSession?.takeUnless { it.isIncognito }?.currentUrl?.let(VaultAccessPolicy::canonicalOrigin))
                        })
                        DropdownMenuItem(text = { Text("Cards & personal records") }, onClick = {
                            showMenu = false
                            onOpenPersonalRecords()
                        })
                        if (activeSession != null && !activeSession.isIncognito) {
                            DropdownMenuItem(text = { Text("Passwords & Autofill") }, onClick = {
                                showMenu = false
                                pendingAutofill = activeSession.id to activeSession.currentUrl
                            })
                            if (activeSession.currentUrl.startsWith("https://")) {
                                DropdownMenuItem(text = { Text("Open full browser for Web Push") }, onClick = {
                                    showMenu = false
                                    if (!BrowserRuntimeOptimizer.openForWebPush(ctx, activeSession.currentUrl)) {
                                        android.widget.Toast.makeText(ctx, "No supported browser available.", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                })
                            }
                        }
                        if (activeSession != null && SecureSignInTarget.originOnly(activeSession.currentUrl) != null) {
                            DropdownMenuItem(
                                text = { Text(if (activeSession.isIncognito) "Private sign-in · Passkey / 2FA" else "Secure sign-in · Passkey / 2FA") },
                                enabled = !activeSession.isLoading,
                                onClick = {
                                    showMenu = false
                                    pendingSecureSignIn = SecureSignInRequest(activeSession.id, activeSession.currentUrl, activeSession.isIncognito)
                                }
                            )
                        }
                        if (activeSession != null) {
                            DropdownMenuItem(
                                text = { Text(if (activeSession.adBlockingEnabled) "Disable ad blocking for site" else "Enable ad blocking for site") },
                                enabled = !activeSession.isLoading && activeSession.rendererAvailable,
                                onClick = {
                                    showMenu = false
                                    if (viewModel.setSiteAdBlocking(activeSession.id, activeSession.currentUrl, !activeSession.adBlockingEnabled)) {
                                        adBlockHelp = true
                                    } else {
                                        android.widget.Toast.makeText(ctx, "Site changed or is not ready.", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                        DropdownMenuItem(text = { Text(if (alertsEnabled) "Turn off browser activity alerts" else "Turn on browser activity alerts") }, onClick = {
                            showMenu = false
                            alertsEnabled = !alertsEnabled
                            BrowserAlerts.setEnabledFromUser(ctx, alertsEnabled)
                            if (alertsEnabled && !BrowserAlerts.available(ctx)) notificationHelp = true
                        })
                        if (siteOrigin != null && siteView != null) {
                            DropdownMenuItem(text = { Text(if (siteAlertsEnabled) "Block site activity alerts" else "Allow site activity alerts") },
                                enabled = activeSession?.isLoading == false,
                                onClick = {
                                    showMenu = false
                                    if (siteAlertsEnabled) {
                                        BrowserSiteNotifications.disable(siteView)
                                        siteAlertsEnabled = false
                                    } else confirmSiteAlerts = true
                                })
                        }
                        DropdownMenuItem(text = { Text("Notification settings") }, onClick = {
                            showMenu = false; notificationHelp = true
                        })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BrowserBg,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = BrowserGray,
                    actionIconContentColor = BrowserGray
                )
            )
        },
        containerColor = BrowserBg
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // ── Session tabs ──────────────────────────────────────────────────
            if (sessions.isNotEmpty()) {
                SessionTabBar(
                    sessions = sessions,
                    onSwitchSession = { viewModel.switchSession(it) },
                    onCloseSession  = { viewModel.closeSession(it) },
                    onNewSession    = { viewModel.newSession() },
                    onNewIncognitoSession = { viewModel.newIncognitoSession() }
                )
            }

            // ── Address bar ───────────────────────────────────────────────────
            AddressBar(
                url = activeSession?.currentUrl ?: "",
                onNavigate = { viewModel.navigate(it) },
                onBack     = { viewModel.back() },
                onForward  = { viewModel.forward() },
                onReload   = { viewModel.reload() }
            )

            if (activeSession?.isLoading == true) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (activeSession?.isIncognito == true) {
                Text("Private session · history is not saved", color = IncognitoAccent,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().background(IncognitoBg).padding(horizontal = 12.dp, vertical = 6.dp))
            }

            // ── WebView embed OR empty state ──────────────────────────────────
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (activeSession != null) {
                    // Read the live WebView outside the key so it participates in the key
                    // expression.  When refreshWebViewsForDisplay() replaces the WebView
                    // instance for a session, the key changes and Compose fully disposes
                    // the old AndroidView and creates a fresh one with the new WebView —
                    // which is the only way to make AndroidView adopt a different view.
                    val webView = viewModel.getWebView(activeSession.id)
                    LaunchedEffect(webView, activeSession.currentUrl, activeSession.isLoading, browserHostResumed) {
                        if (browserHostResumed && webView != null) {
                            BrowserRuntimeOptimizer.configureAndCheck(webView, activeSession.isIncognito, checkPage = !activeSession.isLoading)
                        }
                    }
                    key(activeSession.id, webView) {
                        if (webView != null) {
                            EmbeddedWebView(webView = webView)
                        } else {
                            NoWebViewPlaceholder(onNewSession = { viewModel.refreshWebViewsForDisplay() })
                        }
                    }
                } else {
                    NoSessionsPlaceholder(onNewSession = { viewModel.newSession() })
                }
            }

            HorizontalDivider(color = BrowserBgLight)

            // ── Cookie / Storage panel ────────────────────────────────────────
            BrowserToolsPanel(
                activeSession = activeSession,
                allowDialogs = browserHostResumed,
                getCookies    = { viewModel.getCookies() },
                onSetCookie   = { name, value -> viewModel.setCookie(name, value) },
                onClearCookies        = { viewModel.clearCookies() },
                onClearLocalStorage   = { viewModel.clearLocalStorage() }
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Session Tab Bar
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SessionTabBar(
    sessions: List<com.omnidev.workspace.data.tools.HeadlessBrowserManager.BrowserSessionInfo>,
    onSwitchSession: (String) -> Unit,
    onCloseSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onNewIncognitoSession: () -> Unit
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().background(BrowserBgLight).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(sessions, key = { it.id }) { session ->
            SessionTab(session, { onSwitchSession(session.id) }, { onCloseSession(session.id) })
        }
        item {
            OmniIconButton(onClick = onNewSession) {
                Icon(Icons.Filled.Add, contentDescription = "New tab", tint = BrowserGray)
            }
        }
        item {
            OmniIconButton(onClick = onNewIncognitoSession) {
                Icon(Icons.Filled.VisibilityOff, contentDescription = "New private tab", tint = BrowserGray)
            }
        }
    }
}

@Composable
private fun SessionTab(
    session: com.omnidev.workspace.data.tools.HeadlessBrowserManager.BrowserSessionInfo,
    onSwitch: () -> Unit,
    onClose: () -> Unit
) {
    val bgColor = when {
        session.isIncognito && session.isActive -> IncognitoBg
        session.isIncognito                     -> IncognitoBg.copy(alpha = 0.7f)
        session.isActive                        -> BrowserBg
        else                                    -> BrowserBgLight.copy(alpha = 0.5f)
    }
    val borderColor = when {
        session.isIncognito && session.isActive -> IncognitoAccent
        session.isIncognito                     -> IncognitoAccent.copy(alpha = 0.5f)
        session.isActive                        -> BrowserCyan
        else                                    -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .clickable(onClick = onSwitch)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .widthIn(max = 180.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (session.isLoading) {
            // Small pulsing dot for loading indicator
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(BrowserGreen, CircleShape)
            )
        } else if (session.isIncognito) {
            Icon(
                Icons.Filled.VisibilityOff,
                contentDescription = null,
                tint = IncognitoAccent,
                modifier = Modifier.size(12.dp)
            )
        } else {
            Icon(Icons.Filled.Tab, null, tint = BrowserGray, modifier = Modifier.size(12.dp))
        }
        Text(
            text = session.label,
            color = if (session.isIncognito) IncognitoAccent else if (session.isActive) MaterialTheme.colorScheme.onSurface else BrowserGray,
            fontFamily = FontFamily.Default,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Icon(
            Icons.Filled.Close,
            contentDescription = "Close session",
            tint = BrowserGray,
            modifier = Modifier
                .size(12.dp)
                .clickable(onClick = onClose)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Address Bar
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun AddressBar(
    url: String,
    onNavigate: (String) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit
) {
    var urlInput by rememberSaveable(url) { mutableStateOf(url) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BrowserBgLight)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        OmniIconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Filled.ArrowBack, "Back", tint = BrowserGray, modifier = Modifier.size(18.dp))
        }
        OmniIconButton(onClick = onForward, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Filled.ArrowForward, "Forward", tint = BrowserGray, modifier = Modifier.size(18.dp))
        }
        OmniIconButton(onClick = onReload, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Filled.Refresh, "Reload", tint = BrowserGray, modifier = Modifier.size(18.dp))
        }
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Default,
                color = MaterialTheme.colorScheme.onSurface
            ),
            placeholder = {
                Text("Enter URL…", fontSize = 12.sp,
                    fontFamily = FontFamily.Default, color = BrowserGray)
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onNavigate(urlInput) }),
            shape = RoundedCornerShape(8.dp)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Embedded WebView
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun EmbeddedWebView(webView: WebView) {
    AndroidView(
        factory = {
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView
        },
        modifier = Modifier.fillMaxSize()
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Empty / placeholder states
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NoSessionsPlaceholder(onNewSession: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No browser sessions", color = BrowserGray,
                fontFamily = FontFamily.Default, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onNewSession,
                colors = ButtonDefaults.buttonColors(containerColor = BrowserGreen)
            ) {
                Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("New Session", fontFamily = FontFamily.Default)
            }
        }
    }
}

@Composable
private fun NoWebViewPlaceholder(onNewSession: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("WebView not available for this session",
                color = BrowserGray, fontFamily = FontFamily.Default, fontSize = 13.sp)
            TextButton(onClick = onNewSession) { Text("Restore tab") }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Browser Tools Panel (Cookies + Storage)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun BrowserToolsPanel(
    activeSession: com.omnidev.workspace.data.tools.HeadlessBrowserManager.BrowserSessionInfo?,
    allowDialogs: Boolean,
    getCookies: () -> List<Pair<String, String>>,
    onSetCookie: (String, String) -> Unit,
    onClearCookies: () -> Unit,
    onClearLocalStorage: () -> Unit
) {
    var panelExpanded by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableStateOf(0) }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Panel header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BrowserBgLight)
                .clickable { panelExpanded = !panelExpanded }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Cookie, null, tint = BrowserYellow, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("Browser Tools", color = BrowserYellow,
                fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            if (activeSession != null) {
                Spacer(Modifier.width(6.dp))
                Text("(${activeSession.label})", color = BrowserGray,
                    fontFamily = FontFamily.Default, fontSize = 10.sp)
            }
            Spacer(Modifier.weight(1f))
            Icon(
                if (panelExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                if (panelExpanded) "Collapse" else "Expand",
                tint = BrowserGray, modifier = Modifier.size(16.dp)
            )
        }

        AnimatedVisibility(
            visible = panelExpanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Column(modifier = Modifier.background(BrowserBg)) {
                // Tab selector
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = BrowserBgLight,
                    contentColor = BrowserCyan
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Cookies", fontFamily = FontFamily.Default, fontSize = 11.sp) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Storage", fontFamily = FontFamily.Default, fontSize = 11.sp) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("Session", fontFamily = FontFamily.Default, fontSize = 11.sp) }
                    )
                }

                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    when (selectedTab) {
                        0 -> CookiesTab(
                            allowDialogs = allowDialogs,
                            getCookies       = getCookies,
                            onSetCookie      = onSetCookie,
                            onClearCookies   = onClearCookies
                        )
                        1 -> StorageTab(allowDialogs = allowDialogs, onClearLocalStorage = onClearLocalStorage)
                        2 -> SessionInfoTab(activeSession = activeSession)
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Cookies tab
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CookiesTab(
    allowDialogs: Boolean,
    getCookies: () -> List<Pair<String, String>>,
    onSetCookie: (String, String) -> Unit,
    onClearCookies: () -> Unit
) {
    val cookies = remember(getCookies) { getCookies() }
    var showAddDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(allowDialogs) {
        if (!allowDialogs) {
            showAddDialog = false
            showClearConfirm = false
        }
    }

    Column(modifier = Modifier.padding(8.dp)) {
        // Action row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { showAddDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = BrowserCyan.copy(alpha = 0.2f)),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Filled.Add, null, tint = BrowserCyan, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add Cookie", color = BrowserCyan, fontFamily = FontFamily.Default, fontSize = 11.sp)
            }
            Button(
                onClick = { showClearConfirm = true },
                colors = ButtonDefaults.buttonColors(containerColor = BrowserRed.copy(alpha = 0.15f)),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Filled.Delete, null, tint = BrowserRed, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear All", color = BrowserRed, fontFamily = FontFamily.Default, fontSize = 11.sp)
            }
        }

        if (cookies.isEmpty()) {
            Text("No cookies", color = BrowserGray,
                fontFamily = FontFamily.Default, fontSize = 12.sp,
                modifier = Modifier.padding(8.dp))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(cookies) { (name, value) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BrowserBgLight, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(name, color = BrowserCyan,
                            fontFamily = FontFamily.Default, fontSize = 11.sp,
                            modifier = Modifier.widthIn(max = 130.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(" = ", color = BrowserGray, fontFamily = FontFamily.Default, fontSize = 11.sp)
                        Text("••••••", color = BrowserYellow,
                            fontFamily = FontFamily.Default, fontSize = 11.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (allowDialogs && showAddDialog) {
        AddCookieDialog(
            onConfirm = { name, value ->
                onSetCookie(name, value)
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false }
        )
    }

    if (allowDialogs && showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear All Cookies?") },
            text = { Text("This will delete all cookies for all sessions.") },
            confirmButton = {
                TextButton(onClick = {
                    onClearCookies()
                    showClearConfirm = false
                }) { Text("Clear", color = BrowserRed) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun AddCookieDialog(
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Cookie", fontFamily = FontFamily.Default) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true
                )
                OutlinedTextField(
                    value = value, onValueChange = { value = it },
                    label = { Text("Value") }, singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onConfirm(name.trim(), value.trim()) },
                enabled = name.isNotBlank()
            ) { Text("Add", color = BrowserCyan) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Storage tab
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun StorageTab(allowDialogs: Boolean, onClearLocalStorage: () -> Unit) {
    var showConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(allowDialogs) {
        if (!allowDialogs) showConfirm = false
    }

    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("localStorage", color = BrowserGray,
            fontFamily = FontFamily.Default, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Button(
            onClick = { showConfirm = true },
            colors = ButtonDefaults.buttonColors(containerColor = BrowserRed.copy(alpha = 0.15f))
        ) {
            Icon(Icons.Filled.Delete, null, tint = BrowserRed, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text("Clear localStorage", color = BrowserRed, fontFamily = FontFamily.Default, fontSize = 11.sp)
        }
        Text(
            "Note: clears localStorage for the active session's current page.",
            color = BrowserGray.copy(alpha = 0.7f),
            fontFamily = FontFamily.Default,
            fontSize = 10.sp
        )
    }

    if (allowDialogs && showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Clear localStorage?") },
            text = { Text("This clears all localStorage data on the current page.") },
            confirmButton = {
                TextButton(onClick = {
                    onClearLocalStorage()
                    showConfirm = false
                }) { Text("Clear", color = BrowserRed) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Session info tab
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SessionInfoTab(
    activeSession: com.omnidev.workspace.data.tools.HeadlessBrowserManager.BrowserSessionInfo?
) {
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (activeSession == null) {
            Text("No active session", color = BrowserGray, fontFamily = FontFamily.Default, fontSize = 12.sp)
            return@Column
        }
        SessionInfoRow("ID", activeSession.id)
        SessionInfoRow("Label", activeSession.label)
        SessionInfoRow("URL", activeSession.currentUrl.ifBlank { "(not navigated)" })
        SessionInfoRow("Title", activeSession.title.ifBlank { "(no title)" })
        SessionInfoRow("Loading", if (activeSession.isLoading) "🟡 YES" else "✅ NO")
        SessionInfoRow("Page loads", activeSession.pageLoadCount.toString())
        SessionInfoRow("Mode", if (activeSession.isIncognito) "🕵️ INCOGNITO" else "Normal")
    }
}

@Composable
private fun SessionInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, color = BrowserGray, fontFamily = FontFamily.Default,
            fontSize = 11.sp, modifier = Modifier.width(80.dp))
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Default,
            fontSize = 11.sp, modifier = Modifier.weight(1f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
