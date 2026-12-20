package com.omnidev.workspace.data.mcp.server

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The bridge's settings and its token.
 *
 * Two switches, deliberately separate: [bridgeEnabled] opens the socket, [actionsEnabled] lets a
 * connected computer change the device. Turning the bridge on never turns remote mutation on.
 */
object DeviceMcpSettings {

    private const val PREFS = "device_mcp"
    private const val KEY_TOKEN = "token"
    private const val KEY_BRIDGE = "bridge_enabled"
    private const val KEY_ACTIONS = "actions_enabled"

    private fun prefs(context: Context): SharedPreferences {
        val app = context.applicationContext
        val key = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(
            app,
            PREFS,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun bridgeEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_BRIDGE, false)

    fun setBridgeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BRIDGE, enabled).apply()
    }

    fun actionsEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ACTIONS, false)

    fun setActionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ACTIONS, enabled).apply()
    }

    /** The token the bridge must present. Created on first read so the UI can show it before it is used. */
    @Synchronized
    fun token(context: Context): String {
        prefs(context).getString(KEY_TOKEN, null)?.takeIf { it.length >= 64 }?.let { return it }
        return rotateToken(context)
    }

    /** One tap in Settings. A new token invalidates the bridge and changes the socket name with it. */
    @Synchronized
    fun rotateToken(context: Context): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = bytes.joinToString("") { "%02x".format(it) }
        prefs(context).edit().putString(KEY_TOKEN, token).apply()
        return token
    }

    /**
     * The abstract socket name carries a suffix derived from the token, so another app cannot guess it
     * and rotating the token renames the socket.
     */
    fun socketName(context: Context): String = "omni-mcp-" + sha256(token(context)).take(12)

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/**
 * The inbound call log the user reads: tool, action, verdict and the receipt (which carries node ids),
 * never screen content.
 */
object DeviceMcpCallLog {
    data class Entry(
        val at: Long,
        val tool: String,
        val action: String,
        val verdict: String,
        val receipt: String?
    )

    private const val MAX = 50
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun record(tool: String, action: String, verdict: String, receipt: String?) {
        _entries.value = (listOf(Entry(System.currentTimeMillis(), tool, action, verdict, receipt)) + _entries.value).take(MAX)
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
