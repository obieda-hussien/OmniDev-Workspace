package com.omnidev.workspace.domain.autopilot

/** Diagnostic only. An offered action is not permission or proof of a destination. */
internal object WhatsAppReplyPreview {
    data class Action(
        val creatorMatches: Boolean,
        val sameProfile: Boolean,
        val standardAction: Boolean,
        val freeFormFields: Int,
    )

    fun isWhatsApp(packageName: String): Boolean =
        packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"

    fun available(packageName: String, actions: List<Action>): Boolean {
        if (!isWhatsApp(packageName)) return false
        val action = actions.singleOrNull() ?: return false
        return action.creatorMatches && action.sameProfile && action.standardAction && action.freeFormFields == 1
    }
}
