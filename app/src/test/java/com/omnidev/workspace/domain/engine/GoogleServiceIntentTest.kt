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
        for (request in listOf("What is Google Drive?", "Google Calendar help", "Explain how to delete a Google Calendar event",
            "Publish a video to my YouTube channel", "اشرح إزاي أشارك ملف من الدرايف")) {
            assertEquals(emptyList<String>(), GoogleServiceIntent.preferredTools(request))
        }
    }
    @Test fun explicitSupportedWritesPreferTheServiceButDoNotGrantPermission() {
        assertEquals(listOf("google_drive"), GoogleServiceIntent.preferredTools("شارك الملف من الدرايف"))
        assertEquals(listOf("google_calendar"), GoogleServiceIntent.preferredTools("Create a private event in Google Calendar"))
        assertEquals(listOf("google_editors"), GoogleServiceIntent.preferredTools("أضف نص في Google Docs"))
        assertEquals(listOf("google_tasks"), GoogleServiceIntent.preferredTools("Complete a task in Google Tasks"))
        assertEquals(listOf("google_tasks"), GoogleServiceIntent.preferredTools("Delete a personal task in Google Tasks"))
        assertEquals(listOf("google_calendar"), GoogleServiceIntent.preferredTools("احذف الموعد الخاص في تقويم جوجل"))
        assertEquals(listOf("google_forms_write"), GoogleServiceIntent.preferredTools("Create a draft in Google Forms"))
        assertEquals(listOf("google_editors"), GoogleServiceIntent.preferredTools("Update cells in Google Sheets"))
        assertEquals(listOf("google_contacts"), GoogleServiceIntent.preferredTools("Add a contact in Google Contacts"))
        assertEquals(listOf("google_chat_send"), GoogleServiceIntent.preferredTools("Send a message to Google Chat"))
        assertEquals(listOf("google_slides_write"), GoogleServiceIntent.preferredTools("Create a blank presentation in Google Slides"))
        assertEquals(emptyList<String>(), GoogleServiceIntent.preferredTools("Tell me how to rename a file in Google Drive"))
    }

    @Test fun distinguishesLinkedCreatorReadsFromPublicSearch() {
        assertEquals(listOf("google_tasks"), GoogleServiceIntent.preferredTools("هات مهام جوجل"))
        assertEquals(listOf("google_editors"), GoogleServiceIntent.preferredTools("Read the Google Sheets range"))
        assertEquals(listOf("google_youtube"), GoogleServiceIntent.preferredTools("Show my YouTube channel"))
        assertEquals(emptyList<String>(), GoogleServiceIntent.preferredTools("Search YouTube for music"))
    }
}
