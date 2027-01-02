package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLinkIdentityTest {

    @Test
    fun `a peer with no marker is on the software identity`() {
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, DesktopLinkIdentity.kindFor(null))
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, DesktopLinkIdentity.kindFor(""))
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, DesktopLinkIdentity.kindFor("something-else"))
    }

    @Test
    fun `a marked peer keeps its marker`() {
        assertEquals(DesktopLinkIdentity.KIND_HARDWARE, DesktopLinkIdentity.kindFor("hardware"))
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, DesktopLinkIdentity.kindFor("software"))
    }

    @Test
    fun `the other identity is the one the retry uses`() {
        assertEquals(DesktopLinkIdentity.KIND_SOFTWARE, DesktopLinkIdentity.other(DesktopLinkIdentity.KIND_HARDWARE))
        assertEquals(DesktopLinkIdentity.KIND_HARDWARE, DesktopLinkIdentity.other(DesktopLinkIdentity.KIND_SOFTWARE))
    }

    @Test
    fun `migration is pending only for a software peer with a hardware key available`() {
        assertTrue(DesktopLinkIdentity.migrationPending(DesktopLinkIdentity.KIND_SOFTWARE, true))
        assertFalse(DesktopLinkIdentity.migrationPending(DesktopLinkIdentity.KIND_HARDWARE, true))
        assertFalse(DesktopLinkIdentity.migrationPending(DesktopLinkIdentity.KIND_SOFTWARE, false))
    }
}
