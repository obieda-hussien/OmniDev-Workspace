package com.omnidev.workspace.data.tools

import android.content.ClipData
import android.os.Build
import android.os.PersistableBundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omnidev.workspace.data.admin.CredentialInputGate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProtectedClipboardTest {
    @Test fun vaultLabelBlocksLegacyAndroidClipboardWithoutExtras() {
        assertFalse(ClipboardReadPolicy.canRead(ClipData.newPlainText("OmniVault", "synthetic secret")))
        assertFalse(ClipboardReadPolicy.canRead(null))
        assertTrue(ClipboardReadPolicy.canRead(ClipData.newPlainText("ordinary", "public text")))
    }

    @Test fun sensitivityMetadataIsHonoredEvenBeforeAndroid13() {
        if (Build.VERSION.SDK_INT < 24) return
        val clip = ClipData.newPlainText("ordinary", "synthetic secret")
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        assertFalse(ClipboardReadPolicy.canRead(clip))
    }

    @Test fun protectedInputPausesEvenOrdinaryClipboardReads() {
        assertTrue(CredentialInputGate.acquire())
        try {
            assertFalse(ClipboardReadPolicy.canRead(ClipData.newPlainText("ordinary", "public text")))
        } finally {
            CredentialInputGate.release()
        }
    }
}
