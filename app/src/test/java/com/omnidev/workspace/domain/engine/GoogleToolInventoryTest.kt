package com.omnidev.workspace.domain.engine

import org.junit.Assert.*
import org.junit.Test

class GoogleToolInventoryTest {
    private val tools = listOf("gmail", "google_tasks", "google_contacts", "google_drive", "google_chat",
        "google_chat_send", "google_youtube", "google_forms", "google_forms_write", "google_slides_write",
        "google_calendar", "google_editors", "god_list_directory", "google_unknown")

    @Test fun egyptianConversationFindsTheCompleteInventoryAndPreservesNamedFollowup() {
        val drive = GoogleToolInventory.request("شوف كده ادواتك الجديدة بتاعه جوجل درايف", emptyList())!!
        assertEquals(listOf("google_drive"), GoogleToolInventory.available(drive, tools))
        val broad = GoogleToolInventory.request("عاااااش شطور، و اي تاني عندك تبع جوجل", emptyList())!!
        assertEquals(12, GoogleToolInventory.available(broad, tools).size)
        val past = listOf("طب و الايميل و التاسكس و جهات الاتصال", "دور تاني")
        val retry = GoogleToolInventory.request("يعم دور و بطل غباء", past)!!
        assertEquals(listOf("gmail", "google_tasks", "google_contacts"), GoogleToolInventory.available(retry, tools))
    }

    @Test fun inventoryUsesCurrentPermissionsAndDoesNotClaimAConnection() {
        val q = GoogleToolInventory.request("what Google tools do you have?", emptyList())!!
        val answer = GoogleToolInventory.reply(q, listOf("google_drive", "god_list_directory"))
        assertTrue(answer.contains("`google_drive`"))
        assertFalse(answer.contains("`gmail`"))
        assertFalse(answer.contains("god_list_directory"))
        assertTrue(answer.contains("not checked"))
        assertTrue(GoogleToolInventory.reply(q, emptyList()).contains("No matching"))
    }

    @Test fun referenceDoesNotJumpOverUnrelatedOrActionableTurns() {
        assertNull(GoogleToolInventory.request("دور تاني", listOf("اعرض أدوات جوجل", "افتح ملفات المشروع")))
        assertNull(GoogleToolInventory.request("كمل", listOf("طب و الايميل و التاسكس و جهات الاتصال")))
        assertNull(GoogleToolInventory.request("هات الايميل و التاسكس و جهات الاتصال", emptyList()))
        assertNull(GoogleToolInventory.request("اعرض أدوات جوجل وامسح ملف", emptyList()))
        assertNull(GoogleToolInventory.request("ابحث عن ملف في جوجل درايف", emptyList()))
        assertNull(GoogleToolInventory.request("شوف مهام جوجل", emptyList()))
        assertNull(GoogleToolInventory.request("الايميل و التاسكس", listOf("فتح ملف المشروع")))
    }
}
