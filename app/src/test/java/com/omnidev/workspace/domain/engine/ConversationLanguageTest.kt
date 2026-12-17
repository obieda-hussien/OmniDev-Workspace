package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationLanguageTest {

    @Test
    fun `an Arabic conversation is recognised`() {
        assertEquals(
            ConversationLanguage.ARABIC,
            ConversationLanguage.of("دور على Orion Lab على يوتيوب و افتح فيديو"),
        )
    }

    @Test
    fun `an English conversation is recognised`() {
        assertEquals(
            ConversationLanguage.ENGLISH,
            ConversationLanguage.of("find Orion Lab on YouTube and open a video"),
        )
    }

    @Test
    fun `numbers and punctuation alone do not claim a language`() {
        assertEquals(ConversationLanguage.ENGLISH, ConversationLanguage.of("2026-12-15 21:00"))
        assertEquals(ConversationLanguage.ENGLISH, ConversationLanguage.of(null))
        assertEquals(ConversationLanguage.ENGLISH, ConversationLanguage.of("   "))
    }
}
