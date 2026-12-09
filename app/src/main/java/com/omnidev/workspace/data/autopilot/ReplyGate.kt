package com.omnidev.workspace.data.autopilot

internal object ReplyGate {
    sealed interface Decision {
        data object NoInstruction : Decision
        data object NotCovered : Decision
        data object Allowed : Decision
    }

    private val grantChecks: List<(String, String, String?) -> Boolean> = listOf(
        { text, _, label -> grantsForLabel(text, label) },
        { text, packageName, _ -> grantsForApp(text, packageName) },
    )

    /**
     * The package is passed in rather than decoded from the conversation digest: the stored
     * digest is a bare SHA-256 of package and shortcut, so it carries no app identity.
     */
    fun decide(instruction: String?, packageName: String, conversationLabel: String?): Decision {
        if (instruction.isNullOrBlank()) return Decision.NoInstruction
        val text = instruction.trim()
        return if (grantChecks.any { it(text, packageName, conversationLabel) }) {
            Decision.Allowed
        } else {
            Decision.NotCovered
        }
    }

    private fun grantsForLabel(text: String, label: String?): Boolean {
        val name = label?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        // Match the full affirmative directive so a mention in a denial or condition cannot grant.
        return directive("""reply\s+to\s+(?!any\s)${Regex.escape(name)}""").matches(text)
    }

    private fun grantsForApp(text: String, packageName: String): Boolean {
        val app = when (packageName) {
            "org.telegram.messenger" -> "Telegram"
            "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
            "com.facebook.orca" -> "Messenger"
            else -> return false
        }
        return directive(
            """reply\s+to\s+any\s+(?:$app\s+messages?|messages?\s+on\s+$app)"""
        ).matches(text)
    }

    private fun directive(body: String) = Regex(
        """(?:please\s+)?${body}[.!]?""",
        RegexOption.IGNORE_CASE,
    )
}
