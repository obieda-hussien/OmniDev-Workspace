package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #547 item 3, safety check 3: the query is inspected before it leaves the device. */
class FallbackQueryPolicyTest {

    @Test fun `an ordinary search phrase may leave`() {
        assertNull(FallbackQueryPolicy.rejection("Orion Lab youtube channel"))
        assertNull(FallbackQueryPolicy.rejection("weather in Cairo tomorrow"))
        assertTrue(FallbackQueryPolicy.mayLeaveDevice("best coffee grinder 2026"))
    }

    @Test fun `an email address never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("mail ahmed@example.com about the lease"))
        assertFalse(FallbackQueryPolicy.mayLeaveDevice("contact me at a.b+c@sub.example.co.uk"))
    }

    @Test fun `a phone number never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("call +20 121 229 4336 tomorrow"))
        assertNotNull(FallbackQueryPolicy.rejection("what is 01012345678"))
    }

    @Test fun `a phone number written with separators never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("who owns 202-555-0134"))
        assertNotNull(FallbackQueryPolicy.rejection("look up (202) 555 0134"))
        assertNotNull(FallbackQueryPolicy.rejection("find 555.555.0134 online"))
        assertNull("a date is not a phone number", FallbackQueryPolicy.rejection("schedule for 2026-12-17"))
        assertNull(FallbackQueryPolicy.rejection("latest 5.5-inch phone reviews"))
    }

    @Test fun `a url carrying its own parameters never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("open https://example.test/page?token=abc123"))
        assertNull(FallbackQueryPolicy.rejection("who owns example.test"))
    }

    @Test fun `a file path never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("summarise /home/user/private/notes.txt"))
        assertNotNull(FallbackQueryPolicy.rejection("what is in C:\\Users\\me\\secret.txt"))
        assertNull(FallbackQueryPolicy.rejection("how do I format a usb drive"))
    }

    @Test fun `a credential word never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("rotate the api key for the bot"))
        assertNotNull(FallbackQueryPolicy.rejection("Bearer abcdefghijklmnop"))
        assertNotNull(FallbackQueryPolicy.rejection("my password hint"))
    }

    @Test fun `a short credential named by its label never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("what is token=abc123 for"))
        assertNotNull(FallbackQueryPolicy.rejection("secret: hunter2"))
        assertNotNull(FallbackQueryPolicy.rejection("my password = swordfish"))
        assertNull("a plain word is not a labelled credential", FallbackQueryPolicy.rejection("crypto token price today"))
    }

    @Test fun `a credential-shaped token never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("check sk-abcdefghijklmnop"))
        assertNotNull(FallbackQueryPolicy.rejection("ghp_1234567890abcdefghij"))
        assertNotNull(FallbackQueryPolicy.rejection("what is dGhpcyBpcyBhIHZlcnkgbG9uZyBvcGFxdWUgdG9rZW4"))
    }

    @Test fun `an empty or oversized query never leaves`() {
        assertNotNull(FallbackQueryPolicy.rejection("   "))
        assertNotNull(FallbackQueryPolicy.rejection("x".repeat(FallbackQueryPolicy.MAX_QUERY_CHARS + 1)))
    }
}
