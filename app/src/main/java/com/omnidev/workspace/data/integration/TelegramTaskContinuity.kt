package com.omnidev.workspace.data.integration

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A fresh cross-mode continuation may inspect state but cannot replay a prior mutation. */
internal object TelegramRecoveryInspection : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<TelegramRecoveryInspection>
}

/** Remembers a concrete tool-mode objective, not a checkpoint or permission to replay actions. */
internal class TelegramTaskContinuity(private val capacity: Int) {
    data class Session(val botFingerprint: String, val chatId: Long)
    data class Request(val objective: String, val verifyFirst: Boolean = false) {
        val recoveryContext: String?
            get() = if (verifyFirst) {
                "The owner asked to continue this previous objective. First verify current state with read-only tools. " +
                    "This recovery run can inspect state only. Identify the exact unfinished action before the owner requests it again. " +
                    "If the current state cannot be verified, report the specific blocker instead of restarting the task."
            } else null
    }

    private data class Remembered(val objective: String, val trigger: Long?)
    private val objectives = LinkedHashMap<Session, Remembered>(16, 0.75f, true)

    init {
        require(capacity > 0)
    }

    @Synchronized fun lastTrigger(session: Session): Long? = objectives[session]?.trigger

    @Synchronized fun resolve(session: Session, text: String, trigger: Long? = null): Request? {
        val normalized = normalized(text)
        if (continuation.matches(normalized)) {
            return objectives[session]?.let { Request(it.objective, verifyFirst = true) }
        }

        if (normalized.isNotBlank() && !chatter.matches(normalized) && text.length <= 4_096) {
            objectives[session] = Remembered(text, trigger)
            if (objectives.size > capacity) {
                val entries = objectives.entries.iterator()
                entries.next()
                entries.remove()
            }
        }
        return Request(text)
    }

    @Synchronized fun clear(session: Session) {
        objectives.remove(session)
    }

    companion object {
        fun isContinuation(text: String): Boolean = continuation.matches(normalized(text))

        private fun normalized(text: String) = whitespace.replace(marks.replace(text.trim(), ""), " ")
            .trimEnd { it.isWhitespace() || it in ".!؟?،," }

        private val whitespace = Regex("""\s+""")
        val marks = Regex("""\p{M}+""")
        val continuation = Regex(
            """(?i)(?:(?:طب |طيب )?(?:كمل[ي]?|كملي|استكمل|تابع)(?: (?:بق[يى]|بقى|يا?لا|بسرع[هة]))?|(?:please )?(?:continue|resume|go on|carry on)(?: please)?)"""
        )
        val chatter = Regex(
            """(?i)(?:بسرع[هة]|يلا|تمام|اهو|عا+ش|لي+ه*|ليه كدن?|تبا(?: لي كدن?)?|فك يو|احا(?: بق[يى])?|thanks|thank you|hurry|speed up|ok(?:ay)?)"""
        )
    }
}
