package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.engine.OmniMode

/**
 * What a woken run may use.
 *
 * A wake used to be forced into Chat with its tools cut to a read-only allow-list, then briefly
 * held to a smaller set than an in-app run. The owner's answer was plain: it should act normally.
 * So a woken run now gets exactly the tools an in-app run gets, in the mode it was armed in, and
 * nothing is withheld for being a wake.
 *
 * The standard permission system is untouched and is the only thing that decides execution:
 * `TierToolGate`, the capability the owner granted, `DeviceAccessGuard`, and `ConfirmationGate`
 * where one exists. This policy adds no gate and bypasses none.
 */
internal object EventRunToolPolicy {

    /** Tools a woken run may use: every tool an in-app run may use, with nothing cut for being a wake. */
    fun permittedChatTools(chatTools: Set<String>): Set<String> = chatTools

    /** The exclusions a woken run runs under: only the ones the owner made himself. */
    fun disabledForEventRun(ownerDisabled: Set<String>, chatTools: Set<String>): Set<String> =
        ownerDisabled + (chatTools - permittedChatTools(chatTools))

    /** A wake keeps the mode it was armed in, and falls back to Agent like an in-app action run. */
    fun mode(recorded: String): String = recorded.trim().ifBlank { OmniMode.AGENT.name }
}
