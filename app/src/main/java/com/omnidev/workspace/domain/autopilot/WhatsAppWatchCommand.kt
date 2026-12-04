package com.omnidev.workspace.domain.autopilot

import java.text.Normalizer

/** Narrow local setup intent. A display label is a filter, never authorization or a send target. */
internal data class WhatsAppWatchCommand(val label: String, val requestedAutoReply: Boolean) {
    fun acceptsCandidate(packageName: String, observedLabel: String): Boolean =
        packageName in WHATSAPP_PACKAGES &&
            Normalizer.normalize(observedLabel.trim(), Normalizer.Form.NFC).equals(label, ignoreCase = true)

    companion object {
        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private const val NAME = """([\p{L}\p{M}\p{N}](?:[\p{L}\p{M}\p{N}_'-]| (?! )){0,71})"""
        private const val WHATSAPP = "(?:واتساب|واتس(?: اب)?|whatsapp)"
        private val egyptianReply = Regex(
            """(?:عايز(?:ك)? )?(?:أول|اول) ما (?:تيجي|يجي|توصل) رسالة من $NAME (?:في|على|علي) (?:ال)?$WHATSAPP (?:ترد (?:عليه|عليها)|رد (?:عليه|عليها))(?: و ?تقولي(?: (?:انت|إنت) رديت قولت اي(?:ه)?)?)?""",
            RegexOption.IGNORE_CASE,
        )
        private val egyptianWatch = Regex(
            """(?:عايزك )?(?:راقب|تابع|راقبي|تابعي) (?:رسائل|رسايل|اشعارات|إشعارات)? ?$NAME (?:في|على|علي) (?:ال)?$WHATSAPP""",
            RegexOption.IGNORE_CASE,
        )
        private val englishReply = Regex(
            """(?:when|whenever|as soon as) $NAME messages (?:me )?on whatsapp,? (?:automatically )?reply(?: to them)?(?: and tell me what you said)?""",
            RegexOption.IGNORE_CASE,
        )
        private val englishWatch = Regex(
            """(?:watch|monitor) (?:messages from )?$NAME on whatsapp""",
            RegexOption.IGNORE_CASE,
        )
        private val combinedOrReserved = Regex(
            """(?:^| )(?:and|or|everyone|anyone|all|و|أو|او|الكل|كل|جروب|group)(?: |$)""",
            RegexOption.IGNORE_CASE,
        )

        fun parse(input: String): WhatsAppWatchCommand? {
            if (input.length > 280 || input.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
            val text = Normalizer.normalize(input.trim().trimEnd('.', '!', '؟', '،').trim(), Normalizer.Form.NFC)
                .replace(Regex(" +"), " ")
            for ((pattern, reply) in listOf(egyptianReply to true, englishReply to true,
                egyptianWatch to false, englishWatch to false)) {
                val label = pattern.matchEntire(text)?.groupValues?.get(1)?.trim() ?: continue
                if (label.isNotBlank() && !combinedOrReserved.containsMatchIn(label)) return WhatsAppWatchCommand(label, reply)
            }
            return null
        }
    }
}
