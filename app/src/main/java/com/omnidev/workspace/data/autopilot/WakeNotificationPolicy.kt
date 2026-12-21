package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.background.BackgroundChatRun

/**
 * When a wake is worth a notification.
 *
 * The watch used to post "A watched event was recorded. No reply was sent." for every event it
 * saw, and every run posted a completion notice on top of that, so a watch that did nothing was
 * the loudest thing on the phone. The owner asked for the opposite: hear about it when something
 * was done, something failed, or he has to decide. Everything else stays in the run history he can
 * open himself.
 */
internal object WakeNotificationPolicy {

    /** [didWork] is true when the run used at least one tool, so something actually happened. */
    fun shouldNotify(state: String, didWork: Boolean): Boolean = when (state) {
        BackgroundChatRun.STATE_COMPLETED -> didWork
        BackgroundChatRun.STATE_FAILED -> true
        // He stopped it himself, from the panel; telling him about his own tap is noise.
        BackgroundChatRun.STATE_CANCELLED -> false
        else -> true
    }
}
