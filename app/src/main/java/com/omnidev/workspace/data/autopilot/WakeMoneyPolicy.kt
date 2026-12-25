package com.omnidev.workspace.data.autopilot

/**
 * What a woken run spent, written where the owner can read it.
 *
 * He decided that a run may pay on its own: no withheld tools, no stop-and-ask, no cap. That makes
 * the run history the only place he learns what was charged, so a money step is recognised and
 * recorded there with the amount and what it was for. Nothing here stops, blocks or asks.
 *
 * A line is written only for a step that could move money and that says it is doing so: the tool has
 * to be one that can reach a checkout ([MONEY_TOOLS]) and the step's own intent (its action, goal,
 * target or label) has to name the money verb. A note is only ever written for a call that came back
 * successful; a call that was refused, blocked or failed says so instead of claiming a charge.
 */
internal object WakeMoneyPolicy {

    /**
     * Tools that can reach a checkout on this device: a browser or a screen the agent drives, or a
     * link to another device it drives. A new tool that can move money belongs in this set; a tool
     * that cannot is never a money step, whatever its arguments say.
     */
    private val MONEY_TOOLS = setOf(
        "headless_browser",
        "ui_automation",
        "intelligent_automation",
        "semantic_ui",
        "omni_link",
        "desktop_link",
    )

    /**
     * The step's own intent: what it is doing, where, and what it is aiming at. Ordinary content
     * (a message body, a search query, typed field values) is not intent and is not read here, so a
     * search for "order status" is not a money step. A button label arrives as `text`.
     */
    private val INTENT_KEYS = listOf(
        "action", "goal", "task", "instruction", "command", "selector", "label", "text",
    )

    /**
     * Whole-word money phrases. Ambiguous words are deliberately absent: bare "order" and "cart"
     * describe reading an order as often as placing one, so only the committing phrases count.
     */
    private val PHRASES = listOf(
        "pay", "payment", "pay now", "checkout", "check out", "buy", "buy now", "purchase",
        "place order", "submit order", "confirm order", "complete order", "order now",
        "subscribe", "book now", "booking", "reserve", "top up", "topup", "deposit",
        "ادفع", "دفع", "اشتري", "شراء", "اطلب", "احجز", "حجز", "اشحن", "تحويل",
    )

    /** Argument names that carry an amount the tool itself will charge. */
    private val AMOUNT_KEYS = listOf("amount", "price", "total", "cost", "subtotal", "fee", "sum")

    private val NUMBER = Regex("""\d[\d,]*(?:\.\d+)?""")

    /** A stated amount longer than this is not the amount; the number inside it is. */
    private const val MAX_AMOUNT_CHARS = 24

    /**
     * The history line for a money step, or null when the call is not one. [isError] and
     * [classification] are the tool's own verdict: a step that did not complete never claims a charge.
     */
    fun describe(
        toolName: String,
        arguments: Map<String, String>,
        isError: Boolean,
        classification: String?,
    ): String? {
        val verb = moneyVerb(toolName, arguments) ?: return null
        val what = "$verb via $toolName"
        if (isError) {
            val why = classification?.takeIf { it.isNotBlank() } ?: "error"
            return "Spent: not confirmed ($why) - $what"
        }
        val amount = amountText(arguments)
        return when {
            amount == null -> "Spent: amount not readable ($what)"
            amountHasUnits(amount) -> "Spent: $amount ($what)"
            // A bare number is not an amount he can check against a statement; say so rather than let
            // the line read as if the currency were known.
            else -> "Spent: $amount ($what) (units not stated)"
        }
    }

    /** The money phrase the step names, or null when the step is not about spending. */
    private fun moneyVerb(toolName: String, arguments: Map<String, String>): String? {
        if (toolName.lowercase() !in MONEY_TOOLS) return null
        val intent = intentText(arguments)
        return PHRASES.firstOrNull { phrase -> containsPhrase(intent, phrase) }
    }

    private fun intentText(arguments: Map<String, String>): String =
        INTENT_KEYS.mapNotNull { key ->
            arguments[key] ?: arguments.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
        }.joinToString(" ")

    /**
     * Whole-word containment after every non-letter, non-digit becomes a space, so Arabic and Latin
     * phrases match the same way and "payment" is not matched by "pay" inside another word.
     */
    private fun containsPhrase(text: String, phrase: String): Boolean =
        normalize(text).contains(normalize(phrase))

    /** Lowercased, every non-letter/digit turned into a space, words single-spaced and padded. */
    private fun normalize(text: String): String {
        val words = text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        return " " + words.trim().replace(Regex("""\s+"""), " ") + " "
    }

    /** Whether the stated amount names a currency at all, or is only a number. */
    internal fun amountHasUnits(amount: String): Boolean = amount.any { it.isLetter() || it in "€$£¥₹₽" }

    /**
     * The amount a money-named argument states, as the argument wrote it, so the line keeps the units the
     * tool was given: "1,250.00 EGP" and "$40" rather than 1250 and 40. A bare number is not what he
     * needs to read when the history line is the only thing left. Null when no amount argument states one.
     */
    internal fun amountText(arguments: Map<String, String>): String? {
        val value = AMOUNT_KEYS.asSequence()
            .mapNotNull { key ->
                arguments.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
            }
            .firstOrNull { NUMBER.containsMatchIn(it) } ?: return null
        val trimmed = value.trim().replace(Regex("""\s+"""), " ")
        if (trimmed.length <= MAX_AMOUNT_CHARS) return trimmed
        // A long value still states its units next to the number; keep them rather than dropping back to
        // a bare number, which is the reading this whole line exists to avoid.
        val match = NUMBER.find(trimmed) ?: return null
        val after = trimmed.substring(match.range.last + 1).trim()
        val units = after.split(Regex("""\s+""")).firstOrNull { it.isNotEmpty() && !NUMBER.containsMatchIn(it) }
        return listOfNotNull(match.value, units).joinToString(" ")
    }
}
