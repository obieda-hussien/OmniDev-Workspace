package com.omnidev.workspace.data.integration

import java.util.Locale

/** Owner commands that do not mutate the running conversation remain responsive. */
internal object TelegramRunControl {
    enum class Route { COMMAND, CANCEL, BUSY, START }

    fun route(command: String?, pending: Boolean): Route = when {
        command == "cancel" -> Route.CANCEL
        command in setOf("status", "sessions", "help", "mode") -> Route.COMMAND
        pending -> Route.BUSY
        command != null -> Route.COMMAND
        else -> Route.START
    }

    private val browserDirective = Regex(
        """(?i)^(?:(?:طب|طيب|يلا|بص)\s+)?(?:افتح|إفتح|افتحي|خش|خشي|ادخل|دخلي|سجل الدخول|سجلي الدخول|open|navigate to|go to|sign in|log in)(?=\s|$)"""
    )
    private val browserMention = Regex("""(?i)headless_browser|incognito|browser\b|متصفح|براوزر""")

    fun needsBrowserAction(text: String): Boolean {
        val input = text.trimStart()
        return browserDirective.containsMatchIn(input) && browserMention.containsMatchIn(input)
    }

    /** Convert Telegram's error description into bounded, user-safe guidance; never echo it. */
    fun contactRejection(code: Int, description: String, bot: Boolean): String {
        val reason = description.lowercase(Locale.ROOT)
        return when {
            bot && ("user_bot_to_bot_disabled" in reason || "bot-to-bot" in reason && "disabled" in reason) ->
                "Telegram says bot-to-bot communication is disabled. Enable Bot-to-Bot Communication Mode in @BotFather for both bots. If the other bot is not yours, its owner must enable it."
            "chat not found" in reason && bot ->
                "Telegram could not find that bot chat. Verify the bot username. No message was sent."
            "chat not found" in reason && !bot ->
                "Telegram could not find that private chat. Verify the user ID and ask the person to start this bot."
            else -> "Telegram rejected the message (code $code). No message was sent."
        }
    }
}
