package com.omnidev.workspace.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailConsentOutcomeTest {
    @Test fun AndroidLaunchFailureIsNotAttributedToTheUser() {
        val message = GmailConsentOutcome.issue(false, true, launchFailed = true)
        assertTrue(message.orEmpty().contains("could not open"))
    }

    @Test fun DeveloperErrorInNonOkResultPreservesTheActionableStatus() {
        val message = GmailConsentOutcome.issue(false, true, googleStatus = 10)
        assertTrue(message.orEmpty().contains("SHA-1"))
        assertTrue(message.orEmpty().contains("(10)"))
    }

    @Test fun MissingDataAndNonOkResultNeverEnableTheGrant() {
        assertTrue(GmailConsentOutcome.issue(false, false).orEmpty().contains("did not return"))
        assertTrue(GmailConsentOutcome.issue(true, false).orEmpty().contains("without a result"))
        assertTrue(GmailConsentOutcome.issue(false, true).orEmpty().contains("did not complete"))
        assertNull(GmailConsentOutcome.issue(true, true))
    }

    @Test fun NetworkAndCancellationStatusesAreNotDeveloperErrors() {
        assertEquals("Google could not connect (7). Check the network and try again.",
            GmailConsentOutcome.googleError(7))
        assertTrue(GmailConsentOutcome.googleError(16).contains("interrupted"))
    }
}
