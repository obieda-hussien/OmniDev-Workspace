package com.omnidev.workspace.ui.chat

import android.content.Context
import com.omnidev.workspace.R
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
            RuntimeNotice.Uncertain -> localized.getString(R.string.runtime_uncertain)
            RuntimeNotice.DraftKept -> localized.getString(R.string.runtime_draft_kept)
            RuntimeNotice.UserAction -> localized.getString(R.string.runtime_user_action)
            RuntimeNotice.Authentication -> localized.getString(R.string.runtime_authentication)
            RuntimeNotice.Generic -> localized.getString(R.string.runtime_generic)
        }
    }

    private fun localizedContext(context: Context, language: ConversationLanguage): Context =
        when (language) {
            ConversationLanguage.ENGLISH -> context
            ConversationLanguage.ARABIC -> context.createConfigurationContext(
                android.content.res.Configuration(context.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag("ar"))
                }
            )
        }
}
