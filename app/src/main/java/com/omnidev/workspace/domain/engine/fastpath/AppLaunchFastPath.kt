package com.omnidev.workspace.domain.engine.fastpath

import java.text.Normalizer
import java.util.Locale

/**
 * Resolves a bare "open <app>" command to one installed package, locally and without a model.
 *
 * This is deliberately narrow. It answers only a command that names an app and nothing else, and it
 * answers only when exactly one installed app matches. Anything else - a compound request, a
 * question, a name that fits two apps - returns null and the run goes to the model unchanged. A
 * wrong launch is worse than a slow one, so every uncertain case falls through.
 *
 * The reply for a match is a template in the user's register, not a model turn: the point of the
 * path is that "open YouTube" costs one package lookup and one launch.
 */
internal object AppLaunchFastPath {

    /** The verbs that can introduce a bare launch, in the two languages the app is used in. */
    private val LAUNCH_VERBS = listOf(
        "open", "launch", "start", "run",
        "افتح", "افتحي", "شغل", "شغلي", "شغّل", "ابدا", "ابدأ"
    )

    /**
     * Anything that turns a command into something else. Its presence means the request is not a
     * bare launch: "open YouTube and search for X" must reach the model, not the launcher.
     *
     * These are matched anywhere in the name, because the Arabic conjunction is written joined to
     * the word after it, and a word-list check would miss that form.
     */
    private val NOT_BARE_ANYWHERE = listOf(
        "search", "then", "and ", "\u0627\u0628\u062d\u062b", "\u062f\u0648\u0631", "\u062b\u0645"
    )

    /** Conjunctions that only count as words of their own; "WhatsApp" must not trip on the letter. */
    private val NOT_BARE_WORDS = listOf("and", "for", "with", "\u0648")

    /** More words than this after the verb is a sentence, not an app name. */
    private const val MAX_NAME_WORDS = 4

    /** One installed app: what the launcher would show, and what it would launch. */
    data class InstalledApp(val packageName: String, val label: String)

    /**
     * The package a bare launch command names, or null when the command is not bare, names nothing
     * installed, or fits more than one app.
     */
    fun resolve(command: String, installed: List<InstalledApp>): String? {
        val name = bareAppName(command) ?: return null
        val wanted = normalize(name)
        if (wanted.isEmpty()) return null

        val matches = installed.filter { app ->
            val label = normalize(app.label)
            label == wanted || normalize(app.packageName.substringAfterLast('.')) == wanted
        }
        if (matches.size == 1) return matches.single().packageName

        // A prefix is allowed only when it picks exactly one app: "insta" is not "open instagram".
        val prefixed = installed.filter { normalize(it.label).startsWith(wanted) }
        return prefixed.singleOrNull()?.packageName
    }

    /**
     * The app name a bare command carries, or null when the command is not a bare launch.
     *
     * Strips one leading verb, then refuses anything that is still a sentence: a conjunction, a
     * second verb, a question, or more words than an app name has.
     */
    fun bareAppName(command: String): String? {
        val raw = command.trim()
        if (raw.isEmpty()) return null
        // Checked before any punctuation is stripped: "open YouTube?" ends in a question mark, and
        // trimming it first would turn a question into a command.
        if (raw.contains('?') || raw.contains('\u061F')) return null
        val trimmed = raw.trimEnd('.', '!', '\u060C', ',')

        val lower = trimmed.lowercase(Locale.ROOT)
        val verb = LAUNCH_VERBS.firstOrNull { lower == it || lower.startsWith("$it ") } ?: return null
        val name = trimmed.substring(verb.length).trim().trim('"', '\'', '«', '»')
        if (name.isEmpty()) return null

        val words = name.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size > MAX_NAME_WORDS) return null
        val nameLower = name.lowercase(Locale.ROOT)
        if (NOT_BARE_ANYWHERE.any { nameLower.contains(it) }) return null
        if (words.any { it.lowercase(Locale.ROOT) in NOT_BARE_WORDS }) return null
        return name
    }

    /** Case, diacritics and the Arabic letter variants the same app name is written with. */
    fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "")
        .replace('\u0623', '\u0627').replace('\u0625', '\u0627').replace('\u0622', '\u0627')
        .replace('\u0649', '\u064A').replace('\u0629', '\u0647')
        .lowercase(Locale.ROOT)
        .trim()
}
