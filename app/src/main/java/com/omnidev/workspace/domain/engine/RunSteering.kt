package com.omnidev.workspace.domain.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/** Owned by one run, never shared between sessions. Every consumer sees every revision. */
class RunSteering {
    data class Update(val revision: Long, val text: String)
    private val updates = MutableStateFlow<List<Update>>(emptyList())
    private var finished = false
    val revision: Long get() = updates.value.lastOrNull()?.revision ?: 0L

    @Synchronized
    fun submit(text: String): Update {
        check(!finished) { "The run has just finished. Send this as a new message." }
        require(text.isNotBlank()) { "Write a correction or additional instruction." }
        require(text.length <= 16_000) { "Keep each live instruction within 16,000 characters." }
        require(updates.value.size < 64) { "This run has reached its live instruction limit." }
        require(updates.value.sumOf { it.text.length } + text.length <= 64_000) {
            "This run has reached its live instruction context limit. Finish it before starting another task."
        }
        val update = Update(revision + 1, text.trim())
        updates.value = updates.value + update
        return update
    }

    fun after(revision: Long): List<Update> = updates.value.filter { it.revision > revision }
    fun changed(revision: Long): Boolean = this.revision != revision
    fun check(revision: Long) { if (changed(revision)) throw RunRedirected() }

    @Synchronized
    fun finish(revision: Long): Boolean {
        if (changed(revision)) return false
        finished = true
        return true
    }

    /** The follow-ups up to [revision], in order, as the user wrote them. */
    fun followUps(revision: Long = this.revision): List<String> =
        updates.value.filter { it.revision <= revision }.map { it.text }

    /**
     * The full objective for the runtime's own checks: the original request followed by the corrections.
     *
     * This text is not what the model is shown. The model gets the original once (as the immutable
     * request), the corrections once (as the user's own messages) and one line in RUN STATE saying the
     * latest correction supersedes conflicting earlier instructions. Stating the correction here as well
     * was what made a single mid-run correction reach the model three times and come back as a doubled
     * answer.
     */
    fun objective(original: String, revision: Long = this.revision): String = buildString {
        append(original)
        updates.value.filter { it.revision <= revision }.forEach {
            append("\n\n").append(it.text)
        }
    }

    /** Interrupt model calls/retry waits only. In-flight tools settle under their own timeouts. */
    suspend fun <T> reasoning(revision: Long, block: suspend () -> T): T = coroutineScope {
        check(revision)
        val work = async { block() }
        val redirect = async { updates.first { (it.lastOrNull()?.revision ?: 0L) != revision } }
        try {
            val result = select<T> {
                redirect.onAwait { throw RunRedirected() }
                work.onAwait { it }
            }
            check(revision)
            result
        } finally {
            work.cancel()
            redirect.cancel()
        }
    }
}

/** A control signal, not an API error, tool failure or user Stop. */
internal class RunRedirected : CancellationException("User redirected the active run")
