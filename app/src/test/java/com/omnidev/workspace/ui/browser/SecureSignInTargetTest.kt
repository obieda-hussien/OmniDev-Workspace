package com.omnidev.workspace.ui.browser

import org.junit.Assert.*
import org.junit.Test

class SecureSignInTargetTest {
    @Test fun strippingCallbackPathQueryAndFragmentDoesNotCopySessionState() {
        assertEquals("https://example.com/", SecureSignInTarget.originOnly(
            "https://EXAMPLE.com:443/session/private-step?opaque=sample#callback"
        ))
        assertEquals("https://example.com:8443/", SecureSignInTarget.originOnly("https://example.com:8443/login"))
    }

    @Test fun rejectsNonSecureOrUserInfoDestinations() {
        for (address in listOf("http://example.com", "https://user:dummy@example.com", "about:blank",
            "javascript:alert(1)", "https://example.com:0/test", "https://example.com:70000/test")) {
            assertNull(SecureSignInTarget.originOnly(address))
        }
    }

    @Test fun privateNeverFallsBackToARegularProvider() {
        assertNull(SecureSignInTarget.plan("https://example.com/login", true, "browser", false))
        assertNull(SecureSignInTarget.plan("https://example.com/login", true, null, true))
        val privateLaunch = SecureSignInTarget.plan("https://example.com/login", true, "browser", true)!!
        assertTrue(privateLaunch.ephemeral)
        assertEquals("browser", privateLaunch.provider)
        assertEquals("https://example.com/", privateLaunch.origin)
        assertFalse(SecureSignInTarget.plan("https://example.com/login", false, "browser", false)!!.ephemeral)
    }
}
