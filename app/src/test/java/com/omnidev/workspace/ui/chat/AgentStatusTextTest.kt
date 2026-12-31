package com.omnidev.workspace.ui.chat

import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The run's counter is Latin digits on every phone.
 *
 * A 31-second screen recording on 31 Dec 2026 showed the status line as "step ... · run ...": the
 * fields were populated, but `String.format` with the default locale drew Arabic-Indic digits under
 * an Arabic locale, and that script's zero (U+0660) is a dot glyph. These tests fail if anyone reintroduces a default-locale format.
 */
class AgentStatusTextTest {

    private val original = Locale.getDefault()

    @After
    fun restoreLocale() {
        Locale.setDefault(original)
    }

    @Test
    fun `elapsed is latin digits under an arabic default locale`() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        val rendered = AgentStatusText.elapsed(4_000L)
        assertEquals("00:04", rendered)
        assertFalse(
            "Arabic-Indic digits leaked into the counter: $rendered",
            rendered.any { it in '\u0660'..'\u0669' }
        )
    }

    @Test
    fun `elapsed counts minutes and never goes negative`() {
        assertEquals("01:05", AgentStatusText.elapsed(65_000L))
        assertEquals("00:00", AgentStatusText.elapsed(-5_000L))
    }

    @Test
    fun `a single-step run shows the label and one timer`() {
        assertEquals("Thinking · 00:04", AgentStatusText.line("Thinking", 1, 4_000L))
        assertEquals("Thinking · 00:04", AgentStatusText.line("Thinking", 0, 4_000L))
    }

    @Test
    fun `a multi-step run names the step between the label and the timer`() {
        assertEquals("Thinking · step 2 · 00:07", AgentStatusText.line("Thinking", 2, 7_000L))
        assertTrue(AgentStatusText.line("Completed · app_manager_tool", 3, 9_000L).contains("step 3"))
    }

    @Test
    fun `the base is the label whatever the line shape`() {
        assertEquals("Thinking", AgentStatusText.base("Thinking · 00:04"))
        assertEquals("Thinking", AgentStatusText.base("Thinking · step 2 · 00:07"))
        assertEquals("Completed · app_manager_tool", AgentStatusText.base("Completed · app_manager_tool · 00:09"))
        assertEquals("Planning sub-tasks...", AgentStatusText.base("Planning sub-tasks..."))
    }

    @Test
    fun `the wait note does not hide the base, and a long timer still strips`() {
        // The note is appended after the timer once a model has been pending for a minute. A base
        // that cannot see past it stops matching the fallback, and the live line freezes.
        val waiting = AgentStatusText.line("Thinking", 2, 74_000L) + " · " + AgentStatusText.WAITING_NOTE
        assertEquals("Thinking", AgentStatusText.base(waiting))
        assertEquals("Thinking", AgentStatusText.base("Thinking · 100:12"))
        assertEquals("Thinking", AgentStatusText.base("Thinking · step 3 · 100:12"))
    }

    @Test
    fun `a live line and its fallback snapshot share a base`() {
        val fallback = AgentStatusText.line("Thinking", 1, 0L)
        val live = AgentStatusText.line("Thinking", 1, 4_000L)
        assertEquals(AgentStatusText.base(fallback), AgentStatusText.base(live))
        assertNotEquals(fallback, live)
    }

    @Test
    fun `the line stays latin under an arabic locale`() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        val rendered = AgentStatusText.line("Thinking", 2, 7_000L)
        assertEquals("Thinking · step 2 · 00:07", rendered)
        assertFalse(rendered.any { it in '\u0660'..'\u0669' })
    }
}
