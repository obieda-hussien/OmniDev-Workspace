package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.core.policy.ConfirmationKind

/**
 * What the standing task the owner armed actually requires a wake to do.
 *
 * The owner's rule is necessity, not capability: if the task requires it, the run does it; if not,
 * it does not do it. So the word "delete" in a task proves nothing on its own. A step is allowed
 * only when the task names both the kind of step and the thing it is done to, and the step matches
 * that thing. Everything else fails closed: the run refuses it, writes down what it wanted to do,
 * and leaves it for him.
 *
 * Nothing is inferred. A target the task does not name is never supplied from context, from the
 * model's reasoning, or from what looks tidy.
 */
data class WakeScope(
    val task: String,
    /** Capability to the targets the task names for it. An empty target list grants nothing. */
    val grants: Map<Capability, List<Target>>,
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

    /** Something the task names: a path, a quoted name, an amount of money. */
    data class Target(val text: String, val kind: Kind) {
        enum class Kind { PATH, PHRASE, AMOUNT }
    }

    sealed interface Decision {
        /** Allowed, with the target that required it, or null when the step needs no target. */
        data class Allowed(val target: Target?) : Decision

        /** Refused, with the reason the run writes down. */
        data class Refused(val reason: String) : Decision
    }

    /** True when the task names this kind of step at all. A negated or absent verb does not. */
    fun covers(capability: Capability): Boolean = capability in grants

    fun targets(capability: Capability): List<Target> = grants[capability].orEmpty()

    /** No step of any kind: the task could not be read, and the run must say so rather than act. */
    val isUnreadable: Boolean get() = grants.isEmpty()

    /**
     * Whether a step may run, and why. The only place that decides, so the gate, the ungated file
     * and terminal tools, and the tests all ask the same question.
     */
    fun decide(capability: Capability, step: String, destructive: Boolean = true): Decision {
        if (!covers(capability)) {
            return Decision.Refused("the task does not ask for it")
        }
        if (!destructive) {
            // A step that changes nothing needs no target: reading is not what he was protecting.
            return Decision.Allowed(null)
        }
        val targets = targets(capability)
        if (targets.isEmpty()) {
            // The verb is there but nothing says what it applies to, so nothing is licensed.
            return Decision.Refused("the task names no target for it")
        }
        val matched = targets.firstOrNull { matches(it, step) }
            ?: return Decision.Refused("the task names a different target")
        return Decision.Allowed(matched)
    }

    companion object {
        /** No step at all: a task that names nothing the run may do. */
        fun none(task: String): WakeScope = WakeScope(task, emptyMap())

        /**
         * The scope a task text grants. A capability needs a verb in a clause that is not negated;
         * the targets it is granted for are the ones the task itself names, and a verb with no
         * target is recorded with an empty list so the run can say exactly that when it refuses.
         */
        fun of(task: String): WakeScope {
            val clauses = clausesOf(task).filterNot(::isNegated)
            if (clauses.isEmpty()) return none(task)
            val targets = targetsOf(task)
            val grants = LinkedHashMap<Capability, List<Target>>()
            Capability.values().forEach { capability ->
                val phrases = PHRASES[capability].orEmpty()
                val named = clauses.any { clause ->
                    phrases.any { phrase -> containsPhrase(clause, phrase) }
                }
                if (!named) return@forEach
                grants[capability] = targets.filter { it.kind in kindsFor(capability) }
            }
            return WakeScope(task, grants)
        }

        /** Which kinds of target make sense for each capability. */
        private fun kindsFor(capability: Capability): Set<Target.Kind> = when (capability) {
            Capability.FILE_DELETE, Capability.FILE_OVERWRITE, Capability.SHELL ->
                setOf(Target.Kind.PATH, Target.Kind.PHRASE)
            Capability.SEND, Capability.CONNECTED_APP_ACTION, Capability.MEMORY_DELETE ->
                setOf(Target.Kind.PHRASE)
            Capability.PAYMENT -> setOf(Target.Kind.AMOUNT, Target.Kind.PHRASE)
        }

        /**
         * The verbs, per capability. A verb only counts inside a clause that is not negated, so
         * "do not delete anything" grants nothing at all.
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

        /** Whole words that turn the clause they sit in into a refusal. */
        private val NEGATION_WORDS = listOf(
            "not", "dont", "don", "doesn", "didn", "isn", "aren", "won", "cannot", "cant",
            "never", "without", "avoid", "no", "لا", "بلاش", "بدون", "مش",
        )

        /** Prefixes that negate the word they attach to, as Arabic negation does. */
        private val NEGATION_PREFIXES = listOf("مت", "مش", "متب", "متح")

        /** Words that name a container rather than the thing, so they never bind a target. */
        private val GENERIC = setOf(
            "the", "a", "an", "all", "any", "my", "our", "this", "that", "these", "those", "old",
            "new", "files", "file", "folder", "folders", "directory", "dir", "dirs", "stuff",
            "things", "thing", "everything", "anything", "it", "them", "some", "and", "or",
            "with", "from", "into", "inside", "under", "within", "in", "on", "at", "to", "for",
            "كل", "اي", "أي", "ده", "دي", "بتاع", "بتاعة", "اللي", "من", "في", "على",
        )

        /** Splits the task into clauses, so a negation only cancels its own clause. */
        internal fun clausesOf(task: String): List<String> =
            task.split(Regex("[.,;،؟?!\\n]"))
                .map { normalize(it).trim() }
                .filter { it.isNotEmpty() }

        internal fun isNegated(clause: String): Boolean {
            val padded = " " + clause.trim() + " "
            if (NEGATION_WORDS.any { padded.contains(" $it ") }) return true
            return clause.split(' ').any { word ->
                NEGATION_PREFIXES.any { prefix -> word.startsWith(prefix) && word.length > prefix.length }
            }
        }

        /**
         * The targets the task names: quoted names, paths and file names, amounts of money, and a
         * noun after a locative ("in the builds folder").
         */
        internal fun targetsOf(task: String): List<Target> {
            val found = LinkedHashMap<String, Target>()
            val quoted = LinkedHashSet<String>()
            QUOTED.findAll(task).forEach { match ->
                val text = match.groupValues[1].trim()
                if (text.length >= 2) {
                    quoted += text.lowercase()
                    found.putIfAbsent("p:" + text.lowercase(), Target(text, Target.Kind.PHRASE))
                }
            }
            PATH_TOKEN.findAll(task).forEach { match ->
                val text = match.value.trim().trimEnd('.', ',', '،')
                // A name the task quoted is already bound exactly; a looser path reading of it
                // would let a neighbouring file through on a shared word.
                if (text.length >= 3 && text.lowercase() !in quoted) {
                    found.putIfAbsent("f:" + text.lowercase(), Target(text, Target.Kind.PATH))
                }
            }
            // Matched on the raw text, not the normalized one: a locative followed by a path
            // ("in /sdcard/builds") names no folder of its own, and normalizing would hide the
            // slash and turn the first path segment into one.
            LOCATIVE.findAll(task.lowercase()).forEach { match ->
                val text = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                if (text.length >= 3) found.putIfAbsent("l:" + text, Target(text, Target.Kind.PATH))
            }
            AMOUNT.findAll(task).forEach { match ->
                val text = match.value.replace(",", "").trim()
                if (text.isNotEmpty()) found.putIfAbsent("a:" + text, Target(text, Target.Kind.AMOUNT))
            }
            return found.values.toList()
        }

        private val QUOTED = Regex("[\"«\u201c]([^\"»\u201d]{2,60})[\"»\u201d]")
        private val PATH_TOKEN = Regex("(?:~|\\.{0,2}/)[\\w./-]{2,}|[\\w-]+\\.[A-Za-z0-9]{1,5}\\b")
        private val LOCATIVE = Regex(
            "\\b(?:in|inside|from|under|within)\\s+(?:the\\s+)?([\\w][\\w-]{2,40})" +
                "|(?:في|داخل|جوه|من)\\s+([\\w][\\w-]{2,40})"
        )
        private val AMOUNT = Regex(
            "\\d[\\d,.]*\\s*(?:egp|usd|eur|sar|aed|gbp|جنيه|دولار|يورو|ريال)|[$€]\\s?\\d[\\d,.]*",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Whether a step touches a target the task names.
         *
         * Paths and names are compared by their words, not by prefix: the task's "builds" matches
         * "builds/app.apk" and does not match "photos/app.apk". A name the task quotes must appear
         * as written. An amount must appear in the step.
         */
        internal fun matches(target: Target, step: String): Boolean {
            val stepText = normalize(step)
            val stepWords = stepText.split(' ').filter { it.isNotEmpty() }.toSet()
            return when (target.kind) {
                Target.Kind.AMOUNT ->
                    stepText.replace(" ", "").contains(normalize(target.text).replace(" ", ""))
                Target.Kind.PHRASE -> stepText.contains(normalize(target.text))
                Target.Kind.PATH -> {
                    val keys = keysOf(target.text)
                    if (keys.isEmpty()) return false
                    keys.count { it in stepWords } >= minOf(keys.size, 2)
                }
            }
        }

        /** The distinctive words of a named target: no filler, no one- or two-letter noise. */
        internal fun keysOf(text: String): List<String> =
            normalize(text).split(' ')
                .filter { it.length >= 3 && it !in GENERIC }
                .distinct()

        /**
         * Lowercased, every non-letter and non-digit turned into a space, single-spaced and padded,
         * so a phrase matches whole words in either script and "order" is never found inside
         * "reorder".
         */
        internal fun normalize(text: String): String {
            val words = text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
            return " " + words.trim().replace(Regex("\\s+"), " ") + " "
        }

        /**
         * A phrase match pads the text it searches, because a clause is stored trimmed and a verb
         * at the start of it ("Delete the old files") would otherwise never match " delete ".
         */
        internal fun containsPhrase(normalizedText: String, phrase: String): Boolean =
            (" " + normalizedText.trim() + " ").contains(normalize(phrase))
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

/**
 * Whether a command changes something. A command that only reads needs no named target, which is
 * how a task can say "run the build" without naming a path.
 */
/**
 * Whether a tool call changes something.
 *
 * A terminal command is judged by what it runs, so `ls` passes and `rm` does not. A script runner
 * is judged as destructive whatever it is handed: a script can do anything, and nothing in its text
 * tells the reader it will not.
 */
internal fun isDestructiveTool(toolName: String, target: String): Boolean =
    toolName == "python_runner" || isDestructiveCommand(target)

internal fun isDestructiveCommand(command: String): Boolean {
    val text = " " + command.lowercase().replace(Regex("\\s+"), " ").trim() + " "
    return DESTRUCTIVE_SHELL.any { text.contains(it) }
}

/**
 * The commands that remove or move something. Redirection is deliberately not on this list: a build
 * writes files by design, and refusing every `>` would refuse the task the owner actually wrote.
 */
private val DESTRUCTIVE_SHELL = listOf(
    " rm ", " rmdir ", " mv ", " dd ", " truncate ", " shred ", " unlink ", " mkfs ",
    " git clean", " git reset", " gradle clean", " chmod ", " chown ", " pm uninstall",
    " pm clear", " kill ", " | tee ",
)
