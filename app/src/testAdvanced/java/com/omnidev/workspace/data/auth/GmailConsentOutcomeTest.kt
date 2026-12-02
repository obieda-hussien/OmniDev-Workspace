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
    @Test fun signingFingerprintUsesGoogleCloudCertificateFormat() {
        assertEquals("A9:99:3E:36:47:06:81:6A:BA:3E:25:71:78:50:C2:6C:9C:D0:D8:9D",
            GmailConsentOutcome.certificateSha1("abc".encodeToByteArray()))
    }

    @Test fun missingOrOutdatedPlayServicesIsASeparatePreflightError() {
        assertNull(GmailConsentOutcome.playServicesIssue(0))
        assertTrue(GmailConsentOutcome.playServicesIssue(1).orEmpty().contains("missing"))
        assertTrue(GmailConsentOutcome.playServicesIssue(2).orEmpty().contains("Update"))
    }
}
