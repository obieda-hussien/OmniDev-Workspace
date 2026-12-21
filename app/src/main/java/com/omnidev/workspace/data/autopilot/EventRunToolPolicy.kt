package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.domain.engine.OmniMode
import java.io.File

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
    fun mode(recorded: String): String = recorded.trim().ifBlank { OmniMode.CHAT.name }
}

/**
 * What a woken run may not do while nobody is watching it.
 *
 * The rule the owner gave is "act within permissions I already gave". A wake has no one to confirm
 * a purchase, a booking or a change to something that already exists, so those are held back and
 * the run reports what it would have done. Additive work (creating a new file, appending, writing
 * memory) stays available: that is what a standing task is for.
 */
interface WakeToolGuard {
    /** Tools this run is not offered at all, so the model does not plan around them. */
    fun withheld(): Set<String>

    /** A refusal for one call, or null when the call may proceed to the normal gates. */
    fun denial(name: String, arguments: Map<String, String>): ToolExecutionResult?
}

/** Tools that can spend, book or cancel: they reach his money or his commitments. */
internal val WAKE_SPENDING_TOOLS = setOf("media_generation", "headless_browser", "omni_link")

/**
 * Tools that drive the device, run code or make a request that acts. With no gate in the way, a
 * wake using one of these could tap through a checkout, POST to a booking endpoint or run a script;
 * that is an unattended action nobody approved.
 */
internal val WAKE_EXECUTION_TOOLS = setOf(
    "ui_automation", "semantic_ui", "autofill_assist",
    "network_request", "api_request",
    "python_runner", "python_runtime", "run_script",
    "run_terminal", "direct_terminal", "agent_runtime", "install_tool",
    "system_launcher_tool",
)

/**
 * Tools that change or remove something that was already there. Creating a new file is additive;
 * every one of these can overwrite, and the owner's rule is that an overwrite waits for him.
 */
internal val WAKE_DESTRUCTIVE_FILE_TOOLS = setOf(
    "patch_file_content", "multi_patch_file_content", "delete_file",
    "insert_lines", "replace_lines", "delete_lines", "clear_file", "copy_move",
    "god_write_file", "god_delete_file", "god_copy_file", "secure_delete",
)

/**
 * Tools that put words on someone else's screen. In this version a wake sends one thing: the reply
 * a grant covers, and that goes through the reply path, not a tool. Everything else waits for him.
 */
internal val WAKE_SEND_TOOLS = setOf(
    "gmail", "whatsapp", "telegram_bot", "sendgrid_email", "google_chat_send", "discord_bot", "slack",
)

internal const val WAKE_SPENDING_REFUSAL =
    "This needs someone to approve spending or booking, and no one is watching this run. " +
        "Nothing was spent or booked. Report what you would have done and stop."

internal const val WAKE_EXECUTION_REFUSAL =
    "This drives the device, runs code or makes a request that acts, and no one is watching this " +
        "run to approve it. Nothing was executed. Report what you would have done and stop."

internal const val WAKE_SEND_REFUSAL =
    "A run nobody is watching sends only the reply a grant covers, and that goes through the reply " +
        "path. Nothing was sent. Report what you would have said and stop."

internal const val WAKE_DESTRUCTIVE_REFUSAL =
    "This would change or remove something that already exists, and no one is watching this run. " +
        "Nothing was changed. Report what you would have done and stop."

internal const val WAKE_OVERWRITE_REFUSAL =
    "That file already exists, and no one is watching this run to approve overwriting it. " +
        "Nothing was written. Write to a new file or report what you would have changed."

/**
 * The guard for one wake. [scopePath] is the run's target context, so a relative path is checked
 * against the same directory the file tools would write into.
 */
internal class EventRunToolGuard(private val scopePath: String?) : WakeToolGuard {

    override fun withheld(): Set<String> =
        WAKE_SPENDING_TOOLS + WAKE_EXECUTION_TOOLS + WAKE_SEND_TOOLS + WAKE_DESTRUCTIVE_FILE_TOOLS

    override fun denial(name: String, arguments: Map<String, String>): ToolExecutionResult? = when {
        name in WAKE_SPENDING_TOOLS -> ToolExecutionResult(
            WAKE_SPENDING_REFUSAL, isError = true, classification = "WAKE_NOT_ALLOWED"
        )

        name in WAKE_SEND_TOOLS -> ToolExecutionResult(
            WAKE_SEND_REFUSAL, isError = true, classification = "WAKE_NOT_ALLOWED"
        )

        name in WAKE_DESTRUCTIVE_FILE_TOOLS -> ToolExecutionResult(
            WAKE_DESTRUCTIVE_REFUSAL, isError = true, classification = "WAKE_NOT_ALLOWED"
        )

        name in WAKE_EXECUTION_TOOLS -> ToolExecutionResult(
            WAKE_EXECUTION_REFUSAL, isError = true, classification = "WAKE_NOT_ALLOWED"
        )

        name == "create_file" && targetExists(arguments["path"]) -> ToolExecutionResult(
            WAKE_OVERWRITE_REFUSAL, isError = true, classification = "WAKE_NOT_ALLOWED"
        )

        else -> null
    }

    private fun targetExists(path: String?): Boolean {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val file = File(raw).let { if (it.isAbsolute) it else File(scopePath.orEmpty(), raw) }
        return file.exists()
    }
}
