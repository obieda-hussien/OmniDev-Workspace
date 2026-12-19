package com.omnidev.workspace.domain.engine

/**
 * Every sentence the runtime itself says to the user.
 *
 * One place decides the wording, so a runtime message can never drift back into printing tool
 * output, a classification code, an iteration count or an instruction addressed to the model.
 * Everything here is prose about what happened and what the user can do next.
 */
object RuntimeCopy {

    /** Classification-shaped tokens: an upper-case word with an underscore. */
    private val MACHINE_CODE = Regex("\\b[A-Z][A-Z0-9]*_[A-Z0-9_]+\\b")

    private const val GENERIC = "Something went wrong while I was working on that. Nothing was opened or changed."
    private const val EXHAUSTED =
        "I couldn't finish that step and retrying it did not help. Nothing was opened or changed. " +
            "Tell me to try a different way and I will."
    private const val UNAVAILABLE =
        "A service I needed was temporarily unavailable, so I stopped there. Nothing was opened or changed."
    private const val PERMISSION =
        "Android blocked that step because a permission it needs is missing. Nothing was opened or changed."
    private const val CAPABILITY =
        "A capability that step needs is not available on this device right now. Nothing was opened or changed."
    private const val EXHAUSTED_KEPT =
        "I couldn't finish the last step. What already finished is kept, and I did not change anything else. " +
            "Tell me to try a different way and I will."
    private const val USER_ACTION =
        "This needs you on the device: finish the Android prompt or approval, then tell me to continue. " +
            "Nothing else was changed, and no credential needs to be sent in chat."
    private const val AUTHENTICATION =
        "GitHub needs you to sign in or grant access in Settings before I can continue. Nothing was changed."
    private const val MODE_SWITCH_ASK_AGENT =
        "I can do this in a single pass instead of splitting it across several agents. " +
            "Want me to switch to a single agent and continue?"
    private const val MODE_SWITCH_AUTO_AGENT =
        "I can do this in a single pass, so I am switching to a single agent and continuing."
    private const val MODE_SWITCH_ASK_TEAM =
        "This has several steps that can run side by side. " +
            "Want me to switch to a multi-agent run and continue?"
    private const val MODE_SWITCH_AUTO_TEAM =
        "This has several steps that can run side by side, so I am switching to a multi-agent run and continuing."
    private const val BACKEND_ANDROID_SHELL =
        "That step needed the Android shell, and Shizuku is not running or OmniDev has no access to it, " +
            "so it did not run and nothing was opened or changed. Start Shizuku and give OmniDev access, " +
            "then tell me to continue, or tell me to open the app through the app manager instead."
    private const val BACKEND_RISH =
        "That step needed the privileged shell, and it is not available on this device, so it did not run " +
            "and nothing was opened or changed. Restart the Shizuku setup and give OmniDev access, then tell me to continue."
    private const val BACKEND_TERMUX =
        "That step needed Termux, and OmniDev could not use it on this device, so it did not run and nothing " +
            "was opened or changed. Check that Termux is installed and that its RunCommandService permission and " +
            "allow-external-apps opt-in are granted, then tell me to continue."
    private const val BACKEND_OTHER =
        "That step needed a device capability OmniDev does not have here, so it did not run and nothing was " +
            "opened or changed. Check the device setup for it, then tell me to continue."
    private const val UNCERTAIN =
        "I could not confirm whether that change went through. Check the result before repeating it."

    /**
     * Installed by the app so every sentence comes from Android resources. Null in a JVM test,
     * where the English fallbacks below are the text.
     */
    private var textProvider: ((RuntimeNotice, ConversationLanguage) -> String?)? = null

    fun installTextProvider(provider: ((RuntimeNotice, ConversationLanguage) -> String?)?) {
        textProvider = provider
    }

    /** The sentence for a notice, in the conversation's language. */
    fun text(notice: RuntimeNotice, language: ConversationLanguage = ConversationLanguage.ENGLISH): String =
        textProvider?.invoke(notice, language) ?: english(notice)

    /** The English sentence for a notice, used when no resource provider is installed. */
    fun english(notice: RuntimeNotice): String = when (notice) {
        is RuntimeNotice.ToolFailure -> ToolFailureNotice.sentence(
            notice.subject,
            if (notice.transient) "TOOL_TRANSIENT_FAILURE" else null,
            notice.detail,
        )
        is RuntimeNotice.Exhausted -> when {
            notice.earlierWorkKept -> EXHAUSTED_KEPT
            notice.lastFailure != null -> english(notice.lastFailure)
            else -> EXHAUSTED
        }
        RuntimeNotice.Unavailable -> UNAVAILABLE
        RuntimeNotice.Permission -> PERMISSION
        RuntimeNotice.Capability -> CAPABILITY
        is RuntimeNotice.ModeSwitch -> when {
            notice.toTeam && notice.automatic -> MODE_SWITCH_AUTO_TEAM
            notice.toTeam -> MODE_SWITCH_ASK_TEAM
            notice.automatic -> MODE_SWITCH_AUTO_AGENT
            else -> MODE_SWITCH_ASK_AGENT
        }
        is RuntimeNotice.BackendUnavailable -> when (notice.kind) {
            RuntimeNotice.BackendUnavailable.Backend.RISH -> BACKEND_RISH
            RuntimeNotice.BackendUnavailable.Backend.TERMUX -> BACKEND_TERMUX
            RuntimeNotice.BackendUnavailable.Backend.ANDROID_SHELL -> BACKEND_ANDROID_SHELL
            RuntimeNotice.BackendUnavailable.Backend.OTHER -> BACKEND_OTHER
        }
        RuntimeNotice.Uncertain -> UNCERTAIN
        RuntimeNotice.UserAction -> USER_ACTION
        RuntimeNotice.Authentication -> AUTHENTICATION
        RuntimeNotice.Generic -> GENERIC
    }

    /** True when the text carries runtime diagnostics rather than a sentence for a person. */
    fun looksMachine(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (MACHINE_CODE.containsMatchIn(value)) return true
        val lower = value.lowercase()
        return lower.contains("iteration") ||
            lower.contains("no_verified_progress") ||
            lower.contains("tool surface") ||
            lower.contains("class=") ||
            lower.contains("\"omni_")
    }

    /**
     * A sentence for a failed tool, from [ToolFailureNotice] so the two paths cannot disagree.
     */
    fun toolFailure(
        toolName: String,
        classification: String?,
        detail: String?,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): String = ToolFailureNotice.sentence(toolName, classification, detail, language)

    /**
     * The recovery budget is spent. When the failing tool already produced a plain sentence, that
     * sentence is the answer; otherwise this is the one sentence the user gets.
     */
    fun exhausted(lastFailure: String?, language: ConversationLanguage = ConversationLanguage.ENGLISH): String {
        val known = lastFailure?.trim()?.takeIf { it.isNotEmpty() && !looksMachine(it) }
        return known ?: localized(EXHAUSTED, language)
    }

    /**
     * A user-facing sentence for an error that reached the conversation. Prose passes through
     * unchanged; anything carrying a runtime code is replaced by what it means for the user.
     */
    fun errorSummary(raw: String?, language: ConversationLanguage = ConversationLanguage.ENGLISH): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return localized(GENERIC, language)
        if (!looksMachine(text)) return text
        val code = MACHINE_CODE.find(text)?.value?.uppercase().orEmpty()
        val sentence = when {
            code.contains("USER_ACTION_REQUIRED") || code.contains("CONFIRMATION_REQUIRED") -> USER_ACTION
            code.startsWith("GITHUB_") && (code.contains("AUTH") || code.contains("PERMISSION")) -> AUTHENTICATION
            code.startsWith("TOOL_") || code in TRANSIENT_CODES -> UNAVAILABLE
            code.contains("MUTATION_OUTCOME_UNKNOWN") -> UNCERTAIN
            code.contains("PERMISSION") || code.contains("DENIED") -> PERMISSION
            code.contains("RUNTIME_BACKEND") || code.contains("UNAVAILABLE") ||
                code.contains("CAPABILITY") || code.contains("MISSING") -> CAPABILITY
            else -> GENERIC
        }
        return localized(sentence, language)
    }

    /** The first line of a run that stopped before finishing. */
    fun interruption(reason: String?, language: ConversationLanguage = ConversationLanguage.ENGLISH): String =
        errorSummary(reason, language)

    /**
     * Selects the sentence for the conversation's language.
     *
     * Only English runtime copy exists today: the repository's language gate rejects authored
     * Arabic prose outside reviewed input literals, so an Arabic variant needs a policy decision
     * before it can be written here. The language is threaded through now so that decision
     * changes this function alone.
     */
    private fun localized(sentence: String, language: ConversationLanguage): String = when (language) {
        ConversationLanguage.ENGLISH, ConversationLanguage.ARABIC -> sentence
    }

    private val TRANSIENT_CODES = setOf(
        "TOOL_TRANSIENT_FAILURE",
        "TOOL_TRANSPORT_FAILURE",
        "NETWORK_ERROR",
        "TIMEOUT",
        "TOOL_TRANSPORT_BLOCKED",
    )
}
