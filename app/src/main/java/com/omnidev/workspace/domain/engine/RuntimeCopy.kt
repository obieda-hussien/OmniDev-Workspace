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
    private const val DRAFT_KEPT = "What I had written before I stopped:"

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
        is RuntimeNotice.ToolFailure -> ToolFailureNotice.english(
            notice.subject,
            notice.transient,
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
        is RuntimeNotice.CeilingReached -> ceilingEnglish(notice.used, notice.phase, notice.reason)
        is RuntimeNotice.EmptyAnswers -> emptyAnswersEnglish(notice.count)
        is RuntimeNotice.PlanningFailed -> planningEnglish(notice.cause, notice.detail)
        is RuntimeNotice.AppOpened -> "Opened ${notice.app}."
        is RuntimeNotice.UnfinishedStep -> unfinishedStepEnglish(notice.part)
        RuntimeNotice.Uncertain -> UNCERTAIN
        RuntimeNotice.DraftKept -> DRAFT_KEPT
        RuntimeNotice.UserAction -> USER_ACTION
        RuntimeNotice.Authentication -> AUTHENTICATION
        RuntimeNotice.Generic -> GENERIC
    }

    /**
     * What a run says when the model kept answering nothing. Both halves matter: it stopped, and the
     * cause is the model rather than the request, so the person does not go looking for a fault in
     * what they asked for.
     */
    fun emptyAnswersEnglish(count: Int): String =
        "The model came back empty $count times in a row, so I stopped. " +
            "That is the model itself, not your request."

    /** What a run stopped at the ceiling says, naming the refused request and the reason it had. */
    fun ceilingEnglish(used: Int, phase: String?, reason: CeilingReason?): String = buildString {
        // It says what happened and what the person can do. A sentence that opens with the allowance
        // spent reads as an accusation: nothing was refused for being expensive, the run simply reached
        // a limit, and asking again starts a fresh allowance.
        append("I stopped because this run reached its limit of $used model requests.")
        val forWhat = phase?.trim()?.takeIf { it.isNotEmpty() }
        if (forWhat != null) append(" The request I could not make was the one for $forWhat.")
        val known = reason?.let(::ceilingReasonEnglish)
        if (known != null) append(" The last thing I knew: $known.")
        append(" What is above is what finished. Ask me again and I will pick up from there, " +
            "or split the request into smaller parts.")
    }

    /**
     * The ending for a step the run did not finish. It names the part when the request named it, and
     * says nothing it cannot support: no counter, no strategy, no field name.
     */
    private fun unfinishedStepEnglish(part: String?): String =
        if (part.isNullOrBlank()) "I stopped before finishing that step. What already finished is kept."
        else "I stopped at: $part. What came before it is kept."

    /** The reason as the ending says it: its wording lives here, so the reason itself stays wordless. */
    fun ceilingReasonEnglish(reason: CeilingReason): String = when (reason) {
        is CeilingReason.Planning -> "planning said ${reason.detail}"
        is CeilingReason.AnswerRefused -> "the last answer it refused was about ${reason.subject}"
        is CeilingReason.LastStep -> "the last step failed: " + stepEnglish(reason.notice)
        is CeilingReason.UnfinishedStep -> "it stopped at: " + (reason.notice.part ?: "the step it was on")
    }

    /** A step notice in the few words a reason has room for. */
    private fun stepEnglish(notice: RuntimeNotice): String = when (notice) {
        is RuntimeNotice.ToolFailure ->
            listOfNotNull(notice.subject, notice.detail).joinToString(": ").ifBlank { "a step failed" }
        is RuntimeNotice.Exhausted -> notice.lastFailure?.let(::stepEnglish) ?: "the recovery budget was spent"
        is RuntimeNotice.AppOpened -> notice.app
        is RuntimeNotice.UnfinishedStep -> notice.part ?: "a step it did not finish"
        RuntimeNotice.UserAction -> "Android is waiting for the user"
        RuntimeNotice.Authentication -> "a connected account needs a sign-in"
        RuntimeNotice.Unavailable -> "a remote service answered with a temporary error"
        RuntimeNotice.Permission -> "Android refused the step for a missing permission"
        RuntimeNotice.Capability -> "this device does not have what the step needs"
        else -> "a step failed"
    }

    /** What a run says when planning produced no plan it could use. */
    fun planningEnglish(cause: String, detail: String?): String {
        val why = when (cause) {
            "PLAN_GENERATION_INVALID" ->
                "the model answered the planning request twice with something that is not a usable plan"
            "PLANNING_PROVIDER_UNAVAILABLE" -> "the request that builds the plan failed"
            "PLANNING_CONTEXT_LIMIT" -> "the planning request does not fit this model's context window"
            "PLANNING_TOKEN_BUDGET" -> "there was not enough token budget left to plan"
            "PLAN_COMMIT_REJECTED" -> "the plan could not be saved"
            "UNRESOLVED_SIDE_EFFECT" ->
                "an earlier action's outcome is still unknown, so the plan cannot be rebuilt"
            else -> "planning ended with $cause"
        }
        // The detail is the planner's own code, never the model's text, so it can be shown.
        val known = detail?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        val reason = if (known != null) "$why ($known)" else why
        return "Stopped before this run could plan: $reason. Nothing after this point was attempted."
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
        return known ?: text(RuntimeNotice.Exhausted(), language)
    }

    /**
     * A user-facing sentence for an error that reached the conversation. Prose passes through
     * unchanged; anything carrying a runtime code is replaced by what it means for the user.
     */
    fun errorSummary(raw: String?, language: ConversationLanguage = ConversationLanguage.ENGLISH): String {
        val rawText = raw?.trim().orEmpty()
        if (rawText.isEmpty()) return text(RuntimeNotice.Generic, language)
        // Prose the runtime already wrote for a person passes through unchanged.
        if (!looksMachine(rawText)) return rawText
        val code = MACHINE_CODE.find(rawText)?.value?.uppercase().orEmpty()
        return text(noticeFor(code), language)
    }

    /**
     * The notice a machine code means. The sentence then comes from the same resources as every
     * other runtime sentence, so the code is never shown and the conversation's language decides
     * the wording.
     */
    private fun noticeFor(code: String): RuntimeNotice = when {
        code.contains("USER_ACTION_REQUIRED") || code.contains("CONFIRMATION_REQUIRED") -> RuntimeNotice.UserAction
        code.startsWith("GITHUB_") && (code.contains("AUTH") || code.contains("PERMISSION")) -> RuntimeNotice.Authentication
        code.startsWith("TOOL_") || code in TRANSIENT_CODES -> RuntimeNotice.Unavailable
        code.contains("MUTATION_OUTCOME_UNKNOWN") -> RuntimeNotice.Uncertain
        code.contains("PERMISSION") || code.contains("DENIED") -> RuntimeNotice.Permission
        code.contains("RUNTIME_BACKEND") || code.contains("UNAVAILABLE") ||
            code.contains("CAPABILITY") || code.contains("MISSING") -> RuntimeNotice.Capability
        else -> RuntimeNotice.Generic
    }

    /** The first line of a run that stopped before finishing. */
    fun interruption(reason: String?, language: ConversationLanguage = ConversationLanguage.ENGLISH): String =
        errorSummary(reason, language)

    private val TRANSIENT_CODES = setOf(
        "TOOL_TRANSIENT_FAILURE",
        "TOOL_TRANSPORT_FAILURE",
        "NETWORK_ERROR",
        "TIMEOUT",
        "TOOL_TRANSPORT_BLOCKED",
    )
}
