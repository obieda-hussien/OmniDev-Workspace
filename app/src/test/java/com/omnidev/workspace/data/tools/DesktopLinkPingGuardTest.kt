package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLinkPingGuardTest {

    @Test
    fun `a second ping inside the cooldown is refused`() {
        DesktopLinkPingGuard.clearForTest()
        val start = 1_000_000L

        assertTrue(DesktopLinkPingGuard.tryAcquire("desktop-1", start))
        assertFalse(DesktopLinkPingGuard.tryAcquire("desktop-1", start + 1_000L))
        assertFalse(DesktopLinkPingGuard.tryAcquire("desktop-1", start + DesktopLinkPingGuard.COOLDOWN_MS - 1))
    }

    @Test
    fun `a ping after the cooldown is allowed`() {
        DesktopLinkPingGuard.clearForTest()
        val start = 2_000_000L

        assertTrue(DesktopLinkPingGuard.tryAcquire("desktop-1", start))
        assertTrue(DesktopLinkPingGuard.tryAcquire("desktop-1", start + DesktopLinkPingGuard.COOLDOWN_MS))
    }

    @Test
    fun `the cooldown is per peer`() {
        DesktopLinkPingGuard.clearForTest()
        val start = 3_000_000L

        assertTrue(DesktopLinkPingGuard.tryAcquire("desktop-1", start))
        assertTrue(DesktopLinkPingGuard.tryAcquire("desktop-2", start))
    }

    @Test
    fun `the remaining wait is reported`() {
        DesktopLinkPingGuard.clearForTest()
        val start = 4_000_000L

        DesktopLinkPingGuard.tryAcquire("desktop-1", start)

        assertEquals(
            DesktopLinkPingGuard.COOLDOWN_MS - 10_000L,
            DesktopLinkPingGuard.remainingMillis("desktop-1", start + 10_000L)
        )
        assertEquals(0L, DesktopLinkPingGuard.remainingMillis("desktop-1", start + DesktopLinkPingGuard.COOLDOWN_MS))
        assertEquals(0L, DesktopLinkPingGuard.remainingMillis("unknown-peer", start))
    }
}
