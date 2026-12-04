package com.omnidev.workspace.domain.autopilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppReplyPreviewTest {
    private val supported = WhatsAppReplyPreview.Action(
        creatorMatches = true, sameProfile = true, standardAction = true, freeFormFields = 1,
    )

    @Test fun exactWhatsAppSourceAndOneStandardSameIdentityActionAreRequired() {
        assertTrue(WhatsAppReplyPreview.available("com.whatsapp", listOf(supported)))
        assertTrue(WhatsAppReplyPreview.available("com.whatsapp.w4b", listOf(supported)))
        assertFalse(WhatsAppReplyPreview.available("org.telegram.messenger", listOf(supported)))
        assertFalse(WhatsAppReplyPreview.available("com.whatsapp", listOf(supported, supported)))
        assertFalse(WhatsAppReplyPreview.available("com.whatsapp", emptyList()))
    }

    @Test fun foreignRestrictedOrAmbiguousInputNeverAppearsAvailable() {
        for (action in listOf(
            supported.copy(creatorMatches = false), supported.copy(sameProfile = false),
            supported.copy(standardAction = false), supported.copy(freeFormFields = 0),
            supported.copy(freeFormFields = 2),
        )) assertFalse(WhatsAppReplyPreview.available("com.whatsapp", listOf(action)))
    }
}
