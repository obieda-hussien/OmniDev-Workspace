package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleServiceIntentTest {
    @Test fun explicitReadsInEnglishAndEgyptianRouteToTheRequestedService() {
        assertEquals(listOf("google_drive"), GoogleServiceIntent.preferredTools("دور على ملف الشغل في الدرايف"))
        assertEquals(listOf("google_calendar"), GoogleServiceIntent.preferredTools("شوف مواعيدي في تقويم جوجل"))
        assertEquals(listOf("google_calendar"), GoogleServiceIntent.preferredTools("List today's events on Google Calendar"))
        assertEquals(listOf("google_drive"), GoogleServiceIntent.preferredTools("Search my Google Drive for a document"))
    }

    @Test fun discussionAndWritesDoNotBecomePrivateReads() {
        for (request in listOf("What is Google Drive?", "Google Calendar help", "شارك المستند من الدرايف", "Delete a Google Calendar event")) {
            assertEquals(emptyList<String>(), GoogleServiceIntent.preferredTools(request))
        }
    }
    @Test fun distinguishesLinkedCreatorReadsFromPublicSearch() {
        assertEquals(listOf("google_tasks"), GoogleServiceIntent.preferredTools("هات مهام جوجل"))
        assertEquals(listOf("google_editors"), GoogleServiceIntent.preferredTools("Read the Google Sheets range"))
        assertEquals(listOf("google_youtube"), GoogleServiceIntent.preferredTools("Show my YouTube channel"))
        assertEquals(emptyList<String>(), GoogleServiceIntent.preferredTools("Search YouTube for music"))
    }
}
