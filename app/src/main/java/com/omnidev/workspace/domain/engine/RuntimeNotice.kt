package com.omnidev.workspace.domain.engine

/**
 * A runtime event that needs one sentence for the user, kept separate from how it is worded.
 *
 * The runtime decides what happened; the wording lives in the app's translation resources, so a
 * conversation gets its own language without any prose in Kotlin.
 */
sealed class RuntimeNotice {

    /** A tool could not be reached or failed; [subject] is the readable name of what failed. */
    data class ToolFailure(val subject: String, val detail: String?, val transient: Boolean) : RuntimeNotice()

    /**
     * The recovery budget is spent. When a tool failed, its own notice is the better sentence, but
     * only if nothing earlier in the run succeeded: that notice claims nothing was changed.
     */
    data class Exhausted(
        val lastFailure: RuntimeNotice? = null,
        val earlierWorkKept: Boolean = false,
    ) : RuntimeNotice()

    /** Android is waiting for the user before the run can continue. */
    data object UserAction : RuntimeNotice()

    /** A connected account needs the user to sign in or grant access. */
    data object Authentication : RuntimeNotice()

    /** A remote service answered with a temporary error. */
    data object Unavailable : RuntimeNotice()

    /**
     * The run used every provider request it was allowed. [phase] is what the refused request was for
     * and [reason] is the last thing the run knew about why it could not finish.
     */
    data class CeilingReached(val used: Int, val phase: String?, val reason: CeilingReason?) : RuntimeNotice()

    /**
     * The model answered with neither words nor a tool call [count] times in a row.
     *
     * Asking again cannot make a model that answers nothing say something, so the run stops and says
     * so. The sentence names the model as the cause: a person who reads a budget or a limit here
     * concludes their request was too expensive, which is the opposite of what happened.
     */
    data class EmptyAnswers(val count: Int) : RuntimeNotice()

    /** Planning produced no plan this run could execute; [cause] is the planner's own code. */
    data class PlanningFailed(val cause: String, val detail: String?) : RuntimeNotice()

    /** Android refused the step because a permission is missing. */
    data object Permission : RuntimeNotice()

    /** A capability the step needs is not available on this device. */
    data object Capability : RuntimeNotice()

    /**
     * The runtime proposes running the turn in a different mode. The router's own reason stays in
     * the request for provenance; this is the sentence the person reads.
     *
     * [toTeam] is the direction of the switch, because a proposal that asks for a single agent while
     * offering a multi-agent run contradicts its own card. [automatic] is true when the permission
     * store will apply the switch without asking, so the sentence must not ask.
     */
    data class ModeSwitch(val toTeam: Boolean, val automatic: Boolean = false) : RuntimeNotice()

    /**
     * The step needed a runtime backend this device does not have. [backend] is the domain the ledger
     * blocked, so the sentence can name the concrete cause and the one thing the user can do (#561).
     */
    data class BackendUnavailable(val backend: String) : RuntimeNotice() {
        enum class Backend { ANDROID_SHELL, RISH, TERMUX, OTHER }

        val kind: Backend get() = when (backend) {
            "android-shell" -> Backend.ANDROID_SHELL
            "rish" -> Backend.RISH
            "termux" -> Backend.TERMUX
            else -> Backend.OTHER
        }
    }

    /**
     * The runtime opened an app on a bare "open X" command, without a model call. [app] is the
     * label the person sees in their app drawer, which is the name they used.
     */
    data class AppOpened(val app: String) : RuntimeNotice()

    /**
     * The run stopped on one part of the request. [part] is that part in the person's own words when
     * the request named it, and null when the runtime has no honest name for it.
     */
    data class UnfinishedStep(val part: String?) : RuntimeNotice()

    /** A mutation may or may not have happened. */
    data object Uncertain : RuntimeNotice()

    /** The label above the draft a stopped run had already written. */
    data object DraftKept : RuntimeNotice()

    /** Anything else that stopped the run. */
    data object Generic : RuntimeNotice()
}
