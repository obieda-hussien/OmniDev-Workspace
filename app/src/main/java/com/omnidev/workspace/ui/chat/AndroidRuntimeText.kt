package com.omnidev.workspace.ui.chat

import android.content.Context
import com.omnidev.workspace.R
import com.omnidev.workspace.domain.engine.CeilingReason
import com.omnidev.workspace.domain.engine.ConversationLanguage
import com.omnidev.workspace.domain.engine.RuntimeNotice
import java.util.Locale

/**
 * Runtime sentences from Android resources, so a conversation gets them in its own language.
 *
 * The conversation's language decides the resource set, not the device locale: a person may hold
 * an Arabic conversation on an English phone.
 */
internal object AndroidRuntimeText {

    private const val DETAIL_LIMIT = 120

    /** The request a run was refused, in the conversation's language rather than in English. */
    private fun phaseWord(context: Context, phase: String): String = context.getString(
        when (phase.trim().lowercase()) {
            "planning" -> R.string.runtime_phase_planning
            "the turn" -> R.string.runtime_phase_turn
            "context compaction" -> R.string.runtime_phase_compaction
            "the critic" -> R.string.runtime_phase_critic
            "the team" -> R.string.runtime_phase_team
            else -> R.string.runtime_phase_other
        }
    )

    /** Why the run could not finish, in the conversation's language; the reason itself carries no words. */
    private fun reasonText(context: Context, reason: CeilingReason): String = when (reason) {
        is CeilingReason.Planning ->
            context.getString(R.string.runtime_ceiling_reason_planning, reason.detail.take(DETAIL_LIMIT))
        is CeilingReason.AnswerRefused ->
            context.getString(R.string.runtime_ceiling_reason_refused_answer, reason.subject.take(DETAIL_LIMIT))
        is CeilingReason.UnfinishedStep ->
            context.getString(
                R.string.runtime_ceiling_reason_unfinished,
                reason.notice.part ?: context.getString(R.string.runtime_ceiling_reason_unfinished_part)
            )
        is CeilingReason.LastStep ->
            context.getString(R.string.runtime_ceiling_reason_step, stepText(context, reason.notice))
    }

    /** The step notice in the few words a reason has room for. */
    private fun stepText(context: Context, notice: RuntimeNotice): String = when (notice) {
        is RuntimeNotice.ToolFailure -> listOfNotNull(notice.subject, notice.detail?.trim()?.take(DETAIL_LIMIT))
            .joinToString(": ").ifBlank { context.getString(R.string.runtime_ceiling_step_failed) }
        is RuntimeNotice.Exhausted -> notice.lastFailure?.let { stepText(context, it) }
            ?: context.getString(R.string.runtime_ceiling_step_budget)
        is RuntimeNotice.AppOpened -> notice.app
        RuntimeNotice.UserAction -> context.getString(R.string.runtime_ceiling_step_user_action)
        RuntimeNotice.Authentication -> context.getString(R.string.runtime_ceiling_step_auth)
        RuntimeNotice.Unavailable -> context.getString(R.string.runtime_ceiling_step_unavailable)
        RuntimeNotice.Permission -> context.getString(R.string.runtime_ceiling_step_permission)
        RuntimeNotice.Capability -> context.getString(R.string.runtime_ceiling_step_capability)
        else -> context.getString(R.string.runtime_ceiling_step_failed)
    }

    /** Why planning produced no plan, in the conversation's language. */
    private fun planningCause(context: Context, cause: String): String = context.getString(
        when (cause) {
            "PLAN_GENERATION_INVALID" -> R.string.runtime_planning_invalid
            "PLANNING_PROVIDER_UNAVAILABLE" -> R.string.runtime_planning_unavailable
            "PLANNING_CONTEXT_LIMIT" -> R.string.runtime_planning_context
            "PLANNING_TOKEN_BUDGET" -> R.string.runtime_planning_budget
            "PLAN_COMMIT_REJECTED" -> R.string.runtime_planning_not_saved
            "UNRESOLVED_SIDE_EFFECT" -> R.string.runtime_planning_unknown_effect
            else -> R.string.runtime_planning_other
        }
    )

    fun text(context: Context, notice: RuntimeNotice, language: ConversationLanguage): String {
        val localized = localizedContext(context, language)
        return when (notice) {
            is RuntimeNotice.ToolFailure -> {
                val detail = notice.detail?.trim()?.take(DETAIL_LIMIT)?.takeIf { it.isNotEmpty() }
                val id = when {
                    notice.transient && detail != null -> R.string.runtime_tool_transient
                    notice.transient -> R.string.runtime_tool_transient_plain
                    detail != null -> R.string.runtime_tool_failed
                    else -> R.string.runtime_tool_failed_plain
                }
                if (detail != null) localized.getString(id, notice.subject, detail)
                else localized.getString(id, notice.subject)
            }
            is RuntimeNotice.Exhausted -> when {
                notice.earlierWorkKept -> localized.getString(R.string.runtime_exhausted_kept)
                notice.lastFailure != null -> text(localized, notice.lastFailure, language)
                else -> localized.getString(R.string.runtime_exhausted)
            }
            is RuntimeNotice.CeilingReached -> {
                val phase = notice.phase?.trim()?.takeIf { it.isNotEmpty() }?.let { phaseWord(localized, it) }
                val reason = notice.reason?.let { reasonText(localized, it) }
                when {
                    phase != null && reason != null ->
                        localized.getString(R.string.runtime_ceiling_phase_reason, notice.used, phase, reason)
                    phase != null -> localized.getString(R.string.runtime_ceiling_phase, notice.used, phase)
                    reason != null -> localized.getString(R.string.runtime_ceiling_reason, notice.used, reason)
                    else -> localized.getString(R.string.runtime_ceiling, notice.used)
                }
            }
            is RuntimeNotice.EmptyAnswers -> localized.getString(R.string.runtime_empty_answers, notice.count)
            is RuntimeNotice.PlanningFailed -> {
                val why = planningCause(localized, notice.cause)
                val detail = notice.detail?.trim()?.takeIf { it.isNotEmpty() }?.take(DETAIL_LIMIT)
                if (detail != null) localized.getString(R.string.runtime_planning_detail, why, detail)
                else localized.getString(R.string.runtime_planning, why)
            }
            RuntimeNotice.Unavailable -> localized.getString(R.string.runtime_unavailable)
            RuntimeNotice.Permission -> localized.getString(R.string.runtime_permission)
            RuntimeNotice.Capability -> localized.getString(R.string.runtime_capability)
            is RuntimeNotice.ModeSwitch -> localized.getString(
                when {
                    notice.toTeam && notice.automatic -> R.string.runtime_mode_switch_auto_team
                    notice.toTeam -> R.string.runtime_mode_switch_ask_team
                    notice.automatic -> R.string.runtime_mode_switch_auto_agent
                    else -> R.string.runtime_mode_switch_ask_agent
                }
            )
            is RuntimeNotice.BackendUnavailable -> localized.getString(
                when (notice.kind) {
                    RuntimeNotice.BackendUnavailable.Backend.RISH -> R.string.runtime_backend_rish
                    RuntimeNotice.BackendUnavailable.Backend.TERMUX -> R.string.runtime_backend_termux
                    RuntimeNotice.BackendUnavailable.Backend.ANDROID_SHELL -> R.string.runtime_backend_android_shell
                    RuntimeNotice.BackendUnavailable.Backend.OTHER -> R.string.runtime_backend_other
                }
            )
            is RuntimeNotice.AppOpened -> localized.getString(R.string.runtime_app_opened, notice.app)
            is RuntimeNotice.UnfinishedStep -> notice.part?.takeIf { it.isNotBlank() }?.let {
                localized.getString(R.string.runtime_unfinished_step_named, it)
            } ?: localized.getString(R.string.runtime_unfinished_step)
            RuntimeNotice.Uncertain -> localized.getString(R.string.runtime_uncertain)
            RuntimeNotice.DraftKept -> localized.getString(R.string.runtime_draft_kept)
            RuntimeNotice.UserAction -> localized.getString(R.string.runtime_user_action)
            RuntimeNotice.Authentication -> localized.getString(R.string.runtime_authentication)
            RuntimeNotice.Generic -> localized.getString(R.string.runtime_generic)
        }
    }

    internal fun localizedContext(context: Context, language: ConversationLanguage): Context =
        when (language) {
            ConversationLanguage.ENGLISH -> context
            ConversationLanguage.ARABIC -> context.createConfigurationContext(
                android.content.res.Configuration(context.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag("ar"))
                }
            )
        }
}
