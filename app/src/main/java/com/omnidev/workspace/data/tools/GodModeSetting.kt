package com.omnidev.workspace.data.tools

import com.omnidev.workspace.BuildConfig
import com.omnidev.workspace.OmniDevApp
import com.omnidev.workspace.data.repository.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * The user's God Mode setting, in one place, for callers that hold no settings object.
 *
 * [GodModeFileRouter] takes the flag as a parameter and never reads the setting itself, so every
 * caller decides for itself whether a protected path is escalated. [FileToolManager] is given the
 * value by whoever owns the runtime; a caller with no such owner asks here instead of asserting.
 *
 * Failure reads as off. An uninitialised app, a DataStore that cannot be read, or a build that does
 * not allow the agent all mean no escalation, never silent escalation.
 */
object GodModeSetting {
    suspend fun isEnabled(): Boolean = runCatching {
        SettingsRepository(OmniDevApp.instance.applicationContext).observeGodMode().first() &&
            BuildConfig.ALLOW_AGENT
    }.getOrDefault(false)
}
