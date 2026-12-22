package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.core.policy.ConfirmationKind

/**
 * What the standing task the owner armed allows a wake to do without asking him.
 *
 * The owner's rule, in his words: if the task requires it, the run does it; if not, it does not do
 * it. So the boundary is the task text itself, not a blanket allow and not a blanket deny. This is
 * derived from that text, once, before the run starts, and the run cannot widen it afterwards: the
 * wake has no way to add a capability to this object, and nothing it writes is read back as one.
 *
 * The derivation is deliberately lexical and conservative. A task that says "clean the old build
 * files" grants deletion; a task that says "reply to messages" grants nothing that changes a file,
 * and a run that tries anyway is refused and reported rather than allowed quietly. A phrase the
 * parser does not recognise grants nothing, which costs the owner one re-arm and never costs him a
 * surprise.
 */
data class WakeScope(
    val task: String,
    val capabilities: Set<Capability>,
    /** The phrase in the task that granted each capability, so the history can say why it was done. */
    val evidence: Map<Capability, String>,
) {
    enum class Capability {
        /** Remove a file or a directory. */
        FILE_DELETE,

        /** Change or overwrite something that already exists. */
        FILE_OVERWRITE,

        /** Run a command, a script or a shell. */
        SHELL,

        /** Act through another app's exposed capability. */
        CONNECTED_APP_ACTION,

        /** Permanently forget a saved memory entry. */
        MEMORY_DELETE,

        /** Spend, buy or book. */
        PAYMENT,

        /** Put words on someone else's screen. */
        SEND;

        /** How the run's own prompt names this, in the owner's terms rather than the code's. */
        fun describe(): String = when (this) {
            FILE_DELETE -> "delete files"
            FILE_OVERWRITE -> "change or create files"
            SHELL -> "run commands"
            CONNECTED_APP_ACTION -> "act through other apps"
            MEMORY_DELETE -> "forget saved memories"
            PAYMENT -> "spend money"
            SEND -> "send messages"
        }
    }

    fun covers(capability: Capability): Boolean = capability in capabilities

    /** The phrase that granted this capability, or null when the task does not grant it. */
    fun why(capability: Capability): String? = evidence[capability]

    companion object {
        /** No capability at all: a task that asks for nothing irreversible. */
        fun none(task: String): WakeScope = WakeScope(task, emptySet(), emptyMap())

        /**
         * The scope a task text grants. Whole words only, English and Arabic, so "reorder" is not
         * read as "order" and a file name in the task is not read as a verb.
         */
        fun of(task: String): WakeScope {
            val text = normalize(task)
            if (text.isBlank()) return none(task)
            val granted = LinkedHashMap<Capability, String>()
            PHRASES.forEach { (capability, phrases) ->
                val hit = phrases.firstOrNull { containsPhrase(text, it) } ?: return@forEach
                granted[capability] = hit
            }
            return WakeScope(task, granted.keys.toSet(), granted)
        }

        /**
         * The phrase groups. A capability is granted by naming the act, not by naming an object: a
         * task that mentions "files" without saying what to do with them grants nothing.
         */
        private val PHRASES: Map<Capability, List<String>> = linkedMapOf(
            Capability.FILE_DELETE to listOf(
                "delete", "delete all", "remove", "clean", "clean up", "cleanup", "clear", "wipe",
                "trash", "purge", "امسح", "احذف", "امسحي", "احذفي", "نضف", "نظف", "فرغ",
            ),
            Capability.FILE_OVERWRITE to listOf(
                "edit", "update", "rewrite", "patch", "replace", "overwrite", "fix", "rename", "move",
                "write", "create", "save", "append", "add", "generate", "produce", "copy",
                "عدل", "عدّل", "حدث", "حدّث", "صلح", "صلّح", "غير", "غيّر", "انقل", "رتب",
                "اكتب", "أنشئ", "انشئ", "ضيف", "أضف", "سجل", "سجّل", "انسخ",
            ),
            Capability.SHELL to listOf(
                "run", "run the", "execute", "shell", "terminal", "command", "build", "gradle",
                "compile", "install", "شغل", "شغّل", "نفذ", "نفّذ", "اوامر", "أوامر", "تيرمنال",
                "ابني", "بني", "ثبت", "ثبّت",
            ),
            Capability.CONNECTED_APP_ACTION to listOf(
                "reply", "respond", "answer", "send", "post", "publish", "share", "forward",
                "رد", "ردود", "ابعت", "ابعث", "انشر", "شارك", "حول",
            ),
            Capability.MEMORY_DELETE to listOf(
                "forget", "remove from memory", "delete from memory", "انسى", "امسح من الذاكرة",
            ),
            Capability.PAYMENT to listOf(
                "pay", "buy", "purchase", "order", "book", "subscribe", "checkout",
                "ادفع", "اشتري", "اشترى", "احجز", "اطلب", "اشحن",
            ),
            Capability.SEND to listOf(
                "reply", "respond", "send", "message", "tell", "notify", "رد", "ابعت", "ابعث", "قول",
            ),
        )

        /**
         * Lowercased, every non-letter and non-digit turned into a space, single-spaced and padded,
         * so a phrase matches whole words in either script and "order" is never found inside
         * "reorder".
         */
        internal fun normalize(text: String): String {
            val words = text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
            return " " + words.trim().replace(Regex("\\s+"), " ") + " "
        }

        internal fun containsPhrase(normalizedText: String, phrase: String): Boolean =
            normalizedText.contains(normalize(phrase))
    }
}

/** Which capability an approval kind needs, or null when the kind is not a wake's business. */
internal fun capabilityFor(kind: ConfirmationKind): WakeScope.Capability? = when (kind) {
    ConfirmationKind.SHIZUKU_COMMAND -> WakeScope.Capability.SHELL
    ConfirmationKind.ANDROID_INTENT -> WakeScope.Capability.CONNECTED_APP_ACTION
    ConfirmationKind.CONNECTED_APP_ACTION -> WakeScope.Capability.CONNECTED_APP_ACTION
    ConfirmationKind.MEMORY_DELETE -> WakeScope.Capability.MEMORY_DELETE
    ConfirmationKind.GOD_MODE_FILE_WRITE -> WakeScope.Capability.FILE_OVERWRITE
    ConfirmationKind.GOD_MODE_FILE_DELETE -> WakeScope.Capability.FILE_DELETE
    ConfirmationKind.GOD_MODE_FILE_PATCH -> WakeScope.Capability.FILE_OVERWRITE
    ConfirmationKind.LEARNED_TASK -> null
    ConfirmationKind.ASSISTANT_ACTION -> WakeScope.Capability.CONNECTED_APP_ACTION
}

/**
 * The capability a tool needs, or null when the tool changes nothing.
 *
 * These are the tools that never reach a confirmation gate, so a woken run used to do them
 * unattended: every file mutation and both terminal entries. They are answered by the same scope as
 * the gated ones, through the same decision and the same history line.
 */
internal fun toolCapabilityFor(toolName: String): WakeScope.Capability? = when (toolName) {
    "delete_file", "god_delete_file", "clear_file", "delete_lines", "delete_text" ->
        WakeScope.Capability.FILE_DELETE
    "patch_file_content", "multi_patch_file_content", "insert_lines", "replace_lines",
    "append_to_file", "create_file", "god_write_file", "god_copy_file" ->
        WakeScope.Capability.FILE_OVERWRITE
    "run_terminal", "python_runner" -> WakeScope.Capability.SHELL
    else -> null
}
