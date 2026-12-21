package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.engine.OmniMode

/**
 * What a woken run may use.
 *
 * A wake used to be forced into Chat and its tools were cut to a read-only allow-list, so it could
 * read and then write one sentence. The owner asked for the opposite on Dec 8: a standing task
 * wakes, looks, and can act inside the permissions he already gave. So a woken run now gets the
 * same tool set an in-app run gets, and the gates below it decide what actually executes. This
 * policy touches neither gate:
 *
 *  - `ConfirmationGate` still denies a privileged action when no owner is there to approve it.
 *  - `DeviceAccessGuard` still refuses a capability the owner never granted.
 *
 * The only tools removed are the ones the owner excluded himself from Add to chat.
 */
internal object EventRunToolPolicy {

    /** Tools a woken run may use: every tool an in-app run may use, with nothing cut for being a wake. */
    fun permittedChatTools(chatTools: Set<String>): Set<String> = chatTools

    /** The exclusions a woken run runs under: the owner's own, plus anything this policy withholds. */
    fun disabledForEventRun(ownerDisabled: Set<String>, chatTools: Set<String>): Set<String> =
        ownerDisabled + (chatTools - permittedChatTools(chatTools))

    /** A wake keeps the mode it was armed in instead of being forced into Chat. */
    fun mode(recorded: String): String = recorded.trim().ifBlank { OmniMode.AGENT.name }
}
