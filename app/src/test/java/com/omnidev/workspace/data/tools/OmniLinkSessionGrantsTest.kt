package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniLinkSessionGrantsTest {

    @Test
    fun `a grant is per extension and per capability`() {
        OmniLinkSessionGrants.clearForTest()

        assertFalse(OmniLinkSessionGrants.isGranted("ide/x", "launcher.open_app"))

        OmniLinkSessionGrants.grant("ide/x", "launcher.open_app")

        assertTrue(OmniLinkSessionGrants.isGranted("ide/x", "launcher.open_app"))
        assertFalse(OmniLinkSessionGrants.isGranted("ide/y", "launcher.open_app"))
        assertFalse(OmniLinkSessionGrants.isGranted("ide/x", "launcher.move_items"))
    }

    @Test
    fun `clearing the session removes every grant`() {
        OmniLinkSessionGrants.grant("ide/x", "launcher.open_app")
        OmniLinkSessionGrants.clearForTest()

        assertFalse(OmniLinkSessionGrants.isGranted("ide/x", "launcher.open_app"))
        assertTrue(OmniLinkSessionGrants.snapshot().isEmpty())
    }
}
