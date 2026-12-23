package com.omnidev.workspace.domain.engine

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

/**
 * The objective of the run that dispatched a tool, carried in the coroutine context.
 *
 * A refusal has to be able to tell the user which of their own words caused it, and those have to be the
 * words of this run: a singleton would hand a parallel run the wrong objective, which is worse than naming
 * none. Only the pipeline puts this into context, so MCP calls, routines started outside it, autopilot and
 * direct UI calls run without it, and their messages read exactly as they did before.
 */
class RunObjective private constructor(val text: String) : AbstractCoroutineContextElement(Key) {

    companion object Key : CoroutineContext.Key<RunObjective> {

        /** One line, the shape WakeScopeGate gives an armed task: whitespace collapsed, then capped. */
        internal const val MAX_LENGTH = 160

        /** Null for a blank objective, so the caller keeps today's message instead of quoting nothing. */
        fun of(objective: String?): RunObjective? = objective
            ?.trim()
            ?.replace(Regex("\\s+"), " ")
            ?.take(MAX_LENGTH)
            ?.takeIf { it.isNotEmpty() }
            ?.let(::RunObjective)

        /** The objective of the run this coroutine belongs to, or null when nothing carried one. */
        fun textIn(context: CoroutineContext): String? = context[Key]?.text
    }
}

/** Runs [block] with [objective] visible to whatever it dispatches; leaves the context alone when blank. */
suspend fun <T> withRunObjective(objective: String?, block: suspend () -> T): T {
    val element = RunObjective.of(objective) ?: return block()
    return withContext(element) { block() }
}
