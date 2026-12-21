package com.omnidev.workspace.data.autopilot

/**
 * What a woken run spent, written where the owner can read it.
 *
 * He decided that a run may pay on its own: no withheld tools, no stop-and-ask, no cap. That makes
 * the run history the only place he learns what was charged, so a money step is recognised and
 * recorded there with the amount and what it was for. Nothing here stops, blocks or asks.
 */
internal object WakeMoneyPolicy {

    private val VERBS = listOf(
        "buy", "purchase", "pay", "payment", "checkout", "check out", "place order", "confirm order",
        "subscribe", "booking", "book now", "reserve", "top up", "topup", "deposit", "transfer",
        "wallet", "cart", "order now",
        "ادفع", "دفع", "اشتري", "شراء", "اطلب", "طلب", "احجز", "حجز", "اشحن", "شحن", "تحويل",
    )

    private val AMOUNT = Regex("""\d[\d,]*(?:\.\d+)?""")

    /**
     * The history line for a money step, or null when the call is not one. The amount is the
     * largest number in the arguments; when there is none the line says so instead of guessing.
     */
    fun describe(toolName: String, arguments: Map<String, String>): String? {
        val text = (toolName + " " + arguments.values.joinToString(" ")).lowercase()
        val verb = VERBS.firstOrNull { text.contains(it) } ?: return null
        val amount = amountIn(arguments.values.joinToString(" "))
        val what = "$verb via $toolName"
        return if (amount == null) {
            "Spent: amount not readable ($what)"
        } else {
            "Spent: $amount ($what)"
        }
    }

    /** The largest number in the arguments, in whole units, or null when there is none. */
    internal fun amountIn(text: String): Long? =
        AMOUNT.findAll(text)
            .mapNotNull { it.value.replace(",", "").toDoubleOrNull()?.toLong() }
            .maxOrNull()
}
