package com.omnidev.workspace.data.autopilot

/**
 * Whether a woken run may reply, decided on the conversation's identity rather than its name.
 *
 * A display name is not an identity: two chats can share one, and a name can change. So a reply
 * grant is bound to the conversation digest, and the only way a digest gets bound is a conversation
 * the owner actually picked. Free text like "reply to Riley" binds only when exactly one known
 * conversation carries that label; when two do, or none does, the answer is [Decision.NotCovered]
 * and the run says it needs him to pick. A name is never used to guess between two chats.
 */
internal object ReplyGate {
    sealed interface Decision {
        data object NoInstruction : Decision
        data object NotCovered : Decision
        data object Allowed : Decision
    }

    /**
     * A conversation the watch has seen: the label the notification shows now, whether a reply
     * grant is bound to it, and the name it was granted under (kept so a rename cannot revoke it).
     */
    data class Conversation(
        val digest: String,
        val label: String?,
        val granted: Boolean,
        val grantLabel: String? = null,
    )

    /** The decision, plus the conversation to bind when a name first resolved to exactly one chat. */
    data class Resolution(val decision: Decision, val bind: Conversation? = null)

    fun resolve(
        instruction: String?,
        packageName: String,
        conversationDigest: String?,
        known: List<Conversation>,
    ): Resolution {
        if (instruction.isNullOrBlank()) return Resolution(Decision.NoInstruction)
        val text = instruction.trim()
        // An app-wide grant is written for the app, so no conversation identity is needed.
        if (appWideGrant(text, packageName)) return Resolution(Decision.Allowed)
        val name = nameFromDirective(text) ?: return Resolution(Decision.NotCovered)
        if (conversationDigest.isNullOrBlank()) return Resolution(Decision.NotCovered)

        // A conversation he picked stays granted whatever it is called now: the grant follows the
        // conversation, not the name. The instruction must still name the conversation it was
        // granted under, so "reply to Riley only on weekdays" is not read as a plain grant.
        if (known.any {
                it.granted && it.digest == conversationDigest &&
                    name.equals(it.grantLabel ?: it.label, ignoreCase = true)
            }
        ) {
            return Resolution(Decision.Allowed)
        }

        val named = known.filter { it.label != null && it.label.equals(name, ignoreCase = true) }
        return if (named.size == 1 && named.single().digest == conversationDigest) {
            Resolution(Decision.Allowed, bind = named.single())
        } else {
            Resolution(Decision.NotCovered)
        }
    }

    /** True only for a plain, affirmative grant written for the whole app. */
    fun appWideGrant(instruction: String?, packageName: String): Boolean {
        val text = instruction?.trim().orEmpty()
        if (text.isEmpty()) return false
        return grantsForApp(text, packageName)
    }

    /** The name in a plain "reply to <name>" directive, or null when there is none. */
    internal fun nameFromDirective(text: String): String? {
        val match = directive("""reply\s+to\s+(?!any\s)(.+?)""").matchEntire(text) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() }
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
