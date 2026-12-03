package com.omnidev.workspace.domain.engine

import java.util.concurrent.ConcurrentHashMap

/** Runtime-only proof of entry into the tool. Finalized after all batch dispatches return. */
internal class ToolDispatchJournal {
    private val entered = ConcurrentHashMap.newKeySet<String>()

    fun entered(callId: String) {
        entered.add(callId)
    }

    fun notDispatched(callIds: List<String>): Set<String> {
        val counts = callIds.groupingBy { it }.eachCount()
        return counts.filter { (id, count) -> count == 1 && id.isNotBlank() && id !in entered }.keys
    }
}
