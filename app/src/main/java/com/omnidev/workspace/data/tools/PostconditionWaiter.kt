package com.omnidev.workspace.data.tools

import kotlinx.coroutines.delay

/** How a declared goal was finally observed, and what it cost to observe it. */
data class PostconditionOutcome(
    val verdict: PostconditionVerdict,
    val elapsedMs: Long,
    val polls: Int
) {
    val held: Boolean get() = verdict is PostconditionVerdict.Held
}

/**
 * Watches the screen until the declared goal holds or the deadline passes.
 *
 * This is observation, not retry: the action ran once, and repeating a mutation because the screen
 * was slow is how the same tap lands twice. The clock and the snapshot are injected so the deadline
 * behaviour is proved without a device.
 */
object PostconditionWaiter {
    const val DEFAULT_TIMEOUT_MS = 2_000L
    const val DEFAULT_POLL_MS = 250L

    suspend fun await(
        postcondition: ActionPostcondition,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        pollMs: Long = DEFAULT_POLL_MS,
        snapshot: suspend () -> UiSnapshot,
        now: () -> Long = { System.currentTimeMillis() },
        sleep: suspend (Long) -> Unit = { delay(it) }
    ): PostconditionOutcome {
        val start = now()
        var polls = 0

        suspend fun read(): PostconditionVerdict {
            polls += 1
            return try {
                postcondition.evaluate(snapshot())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PostconditionVerdict.Failed(
                    postcondition.expected,
                    "the screen could not be read: ${error.message.orEmpty().take(80)}"
                )
            }
        }

        var verdict = read()
        while (verdict !is PostconditionVerdict.Held && now() - start < timeoutMs) {
            sleep(pollMs)
            verdict = read()
        }
        return PostconditionOutcome(verdict, now() - start, polls)
    }
}
