package com.omnidev.workspace.data.tools

import android.content.ClipData
import android.os.Build
import com.omnidev.workspace.data.admin.CredentialInputGate

/** Never coerce a protected clip to text or use a privileged read without its metadata. */
internal object ClipboardReadPolicy {
    private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"

    fun canRead(clip: ClipData?): Boolean {
        if (CredentialInputGate.entering || clip == null) return false
        val description = clip.description
        val protectedLabel = description.label?.toString()?.startsWith("OmniVault", ignoreCase = true) == true
        val sensitive = Build.VERSION.SDK_INT >= 24 && description.extras?.getBoolean(SENSITIVE, false) == true
        return !protectedLabel && !sensitive
    }
}
