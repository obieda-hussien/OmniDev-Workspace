package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet

object MemoryTemporal {
    fun isCurrentAt(snippet: KnowledgeSnippet, at: Long): Boolean {
        val started = at >= snippet.validFrom
        val notEnded = snippet.validTo == null || at < snippet.validTo
        return started && notEnded
    }
}
