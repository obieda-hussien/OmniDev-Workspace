package com.omnidev.workspace.core.policy

/** Approval boundary for privileged actions. A missing UI decision denies dispatch. */
fun interface ConfirmationGate {

    /**
     * Request approval for a privileged action.
     *
     * @param kind    The category of action (drives the dialog title/icon).
     * @param preview Human-readable description of EXACTLY what will execute
     *                (e.g. the shell command, the intent details, the file path).
     *                This text is shown verbatim to the user in the UI gate.
     * @param diffContent When non-null, a unified-diff string that will be
     *                    recorded for the review screen. Used for file patches.
     *
     * @return `true` if the action may proceed, `false` if it is denied.
     */
    suspend fun request(
        kind: ConfirmationKind,
        preview: String,
        diffContent: String?
    ): Boolean
}

/**
 * A gate that can say why it refused.
 *
 * The dispatch path used to answer every refusal with "user approval required", which is true in
 * the app and false in a woken run, where there is nobody to ask. A gate that implements this
 * supplies its own sentence, so the model is told what actually happened.
 */
fun interface GateRefusal {
    fun refusal(preview: String): String
}

/**
 * The approve button's text for a confirmation of this kind.
 *
 * Kept in one place because it is a promise to the user, and two dialogs spelling it differently is
 * how a button starts lying. A connected-app action may be remembered for the session or asked
 * every time, and a dialog cannot tell which from the kind alone, so its button says "Approve" and
 * the preview states how long the approval lasts. Every other kind approves exactly the one action
 * the dialog is showing.
 */
fun approveButtonLabel(kind: ConfirmationKind): String =
    if (kind == ConfirmationKind.CONNECTED_APP_ACTION) "Approve" else "Approve once"

/**
 * Taxonomy of privileged actions that pass through the confirmation gate.
 *
 * Kept in `:core` (policy layer); recorded verbatim in the session ledger at the
 * `ChatViewModel` boundary. We deliberately duplicate the enum rather than
 * share it across layers because the policy layer MUST NOT depend on Compose.
 */
enum class ConfirmationKind {
    /** Review semantic reuse of a recipe, independently from device privilege approval. */
    LEARNED_TASK,

    /** A proposed screen-assistant action; the active flavor supplies the gate. */
    ASSISTANT_ACTION,

    /** A Shizuku-issued shell command about to run with shell UID. */
    SHIZUKU_COMMAND,

    /** An Android Intent about to be fired. */
    ANDROID_INTENT,

    /** A capability exposed by another OmniLink-connected application. */
    CONNECTED_APP_ACTION,

    /** God-mode create-file outside the user's Target Context scope. */
    GOD_MODE_FILE_WRITE,

    /** Permanent deletion of a saved memory entry. */
    MEMORY_DELETE,

    /** God-mode delete-file outside the user's Target Context scope. */
    GOD_MODE_FILE_DELETE,

    /** God-mode file patch — a visual diff is shown before approval. */
    GOD_MODE_FILE_PATCH
}
