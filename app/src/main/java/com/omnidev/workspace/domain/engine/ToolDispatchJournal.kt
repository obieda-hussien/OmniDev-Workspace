package com.omnidev.workspace.domain.engine

import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/** Runtime-only proof of entry into the tool. Finalized after all batch dispatches return. */
internal class ToolDispatchJournal {
    private val entered = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val blockedByPriorEffect = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    fun entered(callId: String) {
        entered.add(callId)
    }

    /** A failed attempt cannot clear a barrier that refers to an earlier execution. */
    fun blockedByPriorEffect(callId: String) {
        blockedByPriorEffect.add(callId)
    }

    /** True when this exact call entered the tool: the only proof a failure came from the tool itself. */
    fun ran(callId: String): Boolean = callId.isNotBlank() && callId in entered

    fun notDispatched(callIds: List<String>): Set<String> {
        val counts = callIds.groupingBy { it }.eachCount()
        return counts.filter { (id, count) -> count == 1 && id.isNotBlank() && id !in entered && id !in blockedByPriorEffect }.keys
    }
}
