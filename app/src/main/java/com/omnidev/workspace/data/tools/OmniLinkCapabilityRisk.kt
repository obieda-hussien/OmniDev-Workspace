package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.ipc.OmniLinkTierCapabilityPolicy
import org.json.JSONObject

/**
 * Whether a connected-app capability needs the user's approval, and how often.
 *
 * The decision belongs to the phone, not to the extension. A capability that advertises itself as
 * non-destructive, or as needing no confirmation, cannot talk its way past the dialog: an extension
 * declaring its own risk is not a consent model, because the declaration is the thing being checked.
 *
 * The rule someone can apply to a new capability without asking anyone:
 *
 *  - a capability the user can see happen and undo by hand earns one question per session;
 *  - a capability that runs unseen, for a long time, or against another app earns a question every
 *    time;
 *  - a capability the phone has reviewed as read-only does not ask, because it changes nothing;
 *  - anything the phone cannot classify asks every time, which is the honest default.
 *
 * An extension may only add friction: `destructive` or `requiresConfirmation` set true always means
 * a question, even for a reviewed read-only name.
 */
internal object OmniLinkCapabilityRisk {

    enum class Approval { NEVER, ONCE_PER_SESSION, EVERY_CALL }

    /** Runs unseen, for a long time, or against another app. */
    private val CONSEQUENTIAL = setOf(
        "ide.start_build",
        "ide.start_tests",
        "ide.start_lint",
        "ide.sync_project",
        "launcher.set_folder_rule",
        "launcher.shelf.publish",
        "launcher.save_scene",
        "launcher.apply_scene",
        "launcher.oem.suspend_app"
    )

    /** The user sees it happen and can undo it with their own hands. */
    private val VISIBLE_AND_REVERSIBLE = setOf(
        "launcher.open_app",
        "launcher.open_drawer",
        "launcher.open_action",
        "launcher.set_preference",
        "launcher.set_grid",
        "launcher.set_alias",
        "launcher.move_items",
        "launcher.widget_stacks.select",
        "launcher.create_folder",
        "launcher.create_home_folder"
    )

    /**
     * Whether an approval given for this call may be remembered for the rest of the session.
     *
     * A dry run validates a call and applies nothing, so approving one is not the same question as
     * approving the mutation that may follow: its approval is not remembered, and the next real
     * call asks again. Every-call capabilities are never remembered, and a reviewed read-only name
     * never asks in the first place.
     */
    fun remembersGrant(approval: Approval, dryRun: Boolean): Boolean =
        approval == Approval.ONCE_PER_SESSION && !dryRun

    fun approvalFor(capability: JSONObject?): Approval {
        if (capability == null) return Approval.EVERY_CALL
        if (capability.optBoolean("destructive", false)) return Approval.EVERY_CALL
        if (capability.optBoolean("requiresConfirmation", false)) return Approval.EVERY_CALL
        val name = capability.optString("name")
        return when {
            name in CONSEQUENTIAL -> Approval.EVERY_CALL
            name in VISIBLE_AND_REVERSIBLE -> Approval.ONCE_PER_SESSION
            OmniLinkTierCapabilityPolicy.isReviewedReadOnly(name) -> Approval.NEVER
            else -> Approval.EVERY_CALL
        }
    }
}
