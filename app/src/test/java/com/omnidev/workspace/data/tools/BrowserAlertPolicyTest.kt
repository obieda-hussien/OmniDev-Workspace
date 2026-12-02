package com.omnidev.workspace.data.tools

import org.junit.Assert.*
import org.junit.Test

class BrowserAlertPolicyTest {
    @Test fun `private tabs and missing consent never emit alerts`() {
        assertFalse(BrowserAlertPolicy.shouldPost(true, true, true, 20_000, -1))
        assertFalse(BrowserAlertPolicy.shouldPost(false, false, true, 20_000, -1))
        assertFalse(BrowserAlertPolicy.shouldPost(false, true, false, 20_000, -1))
        assertTrue(BrowserAlertPolicy.shouldPost(false, true, true, 20_000, -1))
    }

    @Test fun `notification delivery is throttled and rejects clock rollback`() {
        assertFalse(BrowserAlertPolicy.shouldPost(false, true, true, 19_999, 10_000))
        assertFalse(BrowserAlertPolicy.shouldPost(false, true, true, 9_999, 10_000))
        assertFalse(BrowserAlertPolicy.shouldPost(false, true, true, -1, -1))
        assertTrue(BrowserAlertPolicy.shouldPost(false, true, true, 20_000, 10_000))
    }
}
