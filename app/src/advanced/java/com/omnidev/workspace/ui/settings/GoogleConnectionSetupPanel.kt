package com.omnidev.workspace.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.auth.GmailConsentOutcome

internal const val GOOGLE_CONNECTION_SETUP = "google_connection_setup"
private const val ANDROID_CLIENT_GUIDE = "https://developers.google.com/android/guides/client-auth"

/** Installed APK signers only. No key or Google account data is read or exposed. */
@Suppress("DEPRECATION")
private fun installedSignerSha1(context: Context): List<String> = runCatching {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    val info = context.packageManager.getPackageInfo(context.packageName, flags)
    val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
    signers.orEmpty().map { GmailConsentOutcome.certificateSha1(it.toByteArray()) }.distinct()
}.getOrDefault(emptyList())

@Suppress("DEPRECATION")
@Composable
internal fun GoogleBuildIdentity() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val signatures = remember(context) { installedSignerSha1(context) }

    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Android package: ${context.packageName}")
            Text("Signing SHA-1: ${signatures.joinToString(" / ").ifBlank { "Unavailable" }}")
        }
    }
    OutlinedButton(enabled = signatures.isNotEmpty(), onClick = {
        val identity = "Android package: ${context.packageName}\n" +
            signatures.joinToString("\n") { "Signing SHA-1: $it" }
        clipboard.setText(AnnotatedString(identity))
    }) { Text("Copy build identity") }
}

@Composable
internal fun GoogleConnectionSetupPanel() {
    val links = LocalUriHandler.current
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Google connection setup", style = MaterialTheme.typography.headlineSmall)
        Text("This Android build identity is used by all Omni Google connections. Each service and action still needs its own permission.")
        GoogleBuildIdentity()
        Text("For a build you own: in Google Auth Platform → Clients, create or find the Android OAuth client that matches this package and signing certificate.")
        Text("Use the Cloud project that already owns this identity. If you need your own client in a different project, use your own build and signing identity. Do not delete another client's registration.")
        Text("Enable the API for the service you want. For an External app in Testing, add the Google account as a test user and add that account to Android. Then return to Connections to authorize that service.")
        Text("Do not paste a client ID or secret here. Google Play services uses the installed app identity; this page does not link accounts or grant access.")
        OutlinedButton(onClick = { links.openUri(ANDROID_CLIENT_GUIDE) }) { Text("Open Google's Android setup guide") }
    }
}
