package com.omnidev.workspace.ui.browser

import org.junit.Assert.*
import org.junit.Test

class BrowserSiteNotificationPolicyTest {
    private val origin = "https://shop.example.com"

    private fun allowed(url: String = "$origin/page", sender: String = origin,
                        main: Boolean = true, visible: Boolean = true, sensitive: Boolean = false,
                        message: String? = "notify", now: Long = 100_000, last: Long = -1) =
        BrowserSiteNotificationPolicy.allowed(origin, url, sender, main, visible, sensitive, message, now, last)

    @Test fun onlyApprovedTopLevelVisibleOriginCanNotify() {
        assertTrue(allowed())
        assertFalse(allowed(sender = "https://evil.example.com"))
        assertFalse(allowed(url = "https://evil.example.com"))
        assertFalse(allowed(sender = "https://shop.example.com.evil.net"))
        assertFalse(allowed(main = false))
        assertFalse(allowed(visible = false))
        assertFalse(allowed(sensitive = true))
        assertFalse(allowed(message = "secret payload"))
    }

    @Test fun notificationRateLimitAndMonotonicClock() {
        assertFalse(allowed(now = 59_999, last = 0))
        assertTrue(allowed(now = 60_000, last = 0))
        assertFalse(allowed(now = 0, last = 10))
    }
}
