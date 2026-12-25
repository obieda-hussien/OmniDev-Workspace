package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A wake may pay on its own, so the history line is the only place the owner learns what it spent.
 * These cases pin three things: the line names the amount and what it was for, only a step that
 * could actually reach a checkout and says it is paying counts as money, and a call that did not
 * complete never claims a charge.
 */
class WakeMoneyPolicyTest {

    @Test
    fun aCheckoutIsRecordedWithItsAmountAndWhatItWasFor() {
        val line = WakeMoneyPolicy.describe(
            "headless_browser",
            mapOf("action" to "click", "text" to "Pay now", "amount" to "250"),
            isError = false,
            classification = null,
        )
        // A bare number says its units are not stated, so the line never implies a currency it was not given.
        assertEquals("Spent: 250 (pay via headless_browser) (units not stated)", line)
    }

    @Test
    fun aMoneyStepWithNoReadableAmountSaysSoInsteadOfGuessing() {
        val line = WakeMoneyPolicy.describe(
            "omni_link",
            mapOf("action" to "checkout"),
            isError = false,
            classification = null,
        )
        assertEquals("Spent: amount not readable (checkout via omni_link)", line)
    }

    @Test
    fun aRefusedStepIsNotReportedAsSpent() {
        val line = WakeMoneyPolicy.describe(
            "headless_browser",
            mapOf("action" to "checkout", "amount" to "250"),
            isError = true,
            classification = "USER_ACTION_REQUIRED",
        )
        assertEquals("Spent: not confirmed (USER_ACTION_REQUIRED) - checkout via headless_browser", line)
    }

    @Test
    fun aFailedStepIsNotReportedAsSpent() {
        val line = WakeMoneyPolicy.describe(
            "headless_browser",
            mapOf("action" to "checkout", "amount" to "250"),
            isError = true,
            classification = null,
        )
        assertEquals("Spent: not confirmed (error) - checkout via headless_browser", line)
    }

    @Test
    fun readingAnOrderIsNotSpending() {
        assertNull(
            WakeMoneyPolicy.describe(
                "headless_browser",
                mapOf("action" to "get_text", "text" to "order status"),
                isError = false,
                classification = null,
            )
        )
        assertNull(
            WakeMoneyPolicy.describe(
                "web_search",
                mapOf("query" to "order status"),
                isError = false,
                classification = null,
            )
        )
    }

    @Test
    fun aToolThatCannotReachACheckoutIsNeverAMoneyStep() {
        // A branch switch, not a purchase.
        assertNull(
            WakeMoneyPolicy.describe(
                "git_manager",
                mapOf("action" to "checkout"),
                isError = false,
                classification = null,
            )
        )
        assertNull(
            WakeMoneyPolicy.describe(
                "search_messages",
                mapOf("query" to "ادفع"),
                isError = false,
                classification = null,
            )
        )
        assertNull(
            WakeMoneyPolicy.describe(
                "read_file",
                mapOf("path" to "pay.txt"),
                isError = false,
                classification = null,
            )
        )
    }

    @Test
    fun anOrdinaryBrowserCallIsNotRecorded() {
        assertNull(
            WakeMoneyPolicy.describe(
                "headless_browser",
                mapOf("action" to "navigate", "url" to "https://example.com/checkout"),
                isError = false,
                classification = null,
            )
        )
    }

    @Test
    fun anArabicMoneyStepIsRecognised() {
        val line = WakeMoneyPolicy.describe(
            "ui_automation",
            mapOf("action" to "tap", "text" to "ادفع الآن", "amount" to "300"),
            isError = false,
            classification = null,
        )
        assertEquals("Spent: 300 (ادفع via ui_automation) (units not stated)", line)
    }

    @Test
    fun amountsAreReadAsWholeUnitsFromMoneyArguments() {
        assertEquals("1,250.00 EGP", WakeMoneyPolicy.amountText(mapOf("total" to "1,250.00 EGP")))
        assertEquals("$40", WakeMoneyPolicy.amountText(mapOf("amount" to "$40")))
        assertEquals("0", WakeMoneyPolicy.amountText(mapOf("amount" to "0")))
        assertFalse(WakeMoneyPolicy.amountHasUnits("0"))
        assertTrue(WakeMoneyPolicy.amountHasUnits("149.00 EGP"))
        assertTrue(WakeMoneyPolicy.amountHasUnits("$40"))
        assertNull(WakeMoneyPolicy.amountText(mapOf("timeout_ms" to "3000")))
        assertNull(WakeMoneyPolicy.amountText(mapOf("amount" to "no numbers here")))
        // A long value still states its units beside the number; dropping to a bare number would put the
        // reader back where this line started.
        assertEquals("149.00 EGP", WakeMoneyPolicy.amountText(mapOf("amount" to "149.00 EGP incl. shipping and tax")))
    }
}
