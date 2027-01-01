package com.omnidev.workspace.ui.chat

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.omnidev.workspace.domain.engine.ConversationLanguage

/**
 * A string in the conversation's language, not the device's.
 *
 * A person may hold an Arabic conversation on an English phone, so `stringResource` - which follows
 * the device locale - would answer in the wrong language. The runtime sentences already choose their
 * resource set from the conversation; the chat surfaces do the same here.
 */
@Composable
internal fun conversationString(language: ConversationLanguage, @StringRes id: Int, vararg args: Any): String {
    val context = LocalContext.current
    val resources = AndroidRuntimeText.localizedContext(context, language).resources
    return if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
}
