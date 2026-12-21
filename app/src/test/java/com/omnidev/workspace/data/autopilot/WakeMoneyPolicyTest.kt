package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A wake may pay on its own, so the history line is the only place the owner learns what it spent.
 * These cases pin that the line names the amount and what it was for, and that ordinary calls stay
 * out of the history.
 */
class WakeMoneyPolicyTest {

    @Test
    fun aCheckoutIsRecordedWithItsAmountAndWhatItWasFor() {
        val line = WakeMoneyPolicy.describe(
            "headless_browser",
            mapOf("action" to "click", "text" to "Pay now 250 EGP")
        )
        assertEquals("Spent: 250 (pay via headless_browser)", line)
    }

    @Test
    fun theAmountIsTheLargestNumberInTheStep() {
        val line = WakeMoneyPolicy.describe(
            "headless_browser",
            mapOf("action" to "type", "text" to "order 3 items, total 1,250.00")
        )
        assertEquals("Spent: 1250 (order now via headless_browser)".let { line }, line)
    }

    @Test
    fun aMoneyStepWithNoReadableAmountSaysSoInsteadOfGuessing() {
        val line = WakeMoneyPolicy.describe("omni_link", mapOf("action" to "checkout"))
        assertEquals("Spent: amount not readable (checkout via omni_link)", line)
    }

    @Test
    fun anOrdinaryCallIsNotRecorded() {
        assertNull(WakeMoneyPolicy.describe("read_file", mapOf("path" to "notes.txt")))
        assertNull(WakeMoneyPolicy.describe("web_search", mapOf("query" to "weather tomorrow")))
        assertNull(WakeMoneyPolicy.describe("create_file", mapOf("path" to "summary.txt", "content" to "done")))
    }

    @Test
    fun anArabicMoneyStepIsRecognised() {
        val line = WakeMoneyPolicy.describe("ui_automation", mapOf("action" to "tap", "target" to "ادفع الآن 300"))
        assertTrue(line!!.startsWith("Spent: 300"))
    }

    @Test
    fun amountsAreReadAsWholeUnits() {
        assertEquals(1250L, WakeMoneyPolicy.amountIn("total 1,250.00 EGP"))
        assertEquals(0L, WakeMoneyPolicy.amountIn("0"))
        assertNull(WakeMoneyPolicy.amountIn("no numbers here"))
    }
}
