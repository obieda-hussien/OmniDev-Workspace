package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class MemoryContextBlockTest {

    private fun snippet(id: Long, content: String, sourceType: String = "", sourceRef: String = "") =
        KnowledgeSnippet(
            id = id,
            category = "user_preference",
            content = content,
            sourceType = sourceType,
            sourceRef = sourceRef
        )

    @Test fun nothingToInjectRendersNothing() {
        assertNull(memoryContextBlock(emptyList(), emptyList(), emptyList()))
    }

    @Test fun blockCarriesTheSourceOfEachMemory() {
        val block = memoryContextBlock(
            projectRules = emptyList(),
            userPreferences = listOf(snippet(3, "Dinner at eight", "chat_message", "msg-1234")),
            architectureNotes = emptyList()
        )
        assertTrue(block!!.contains("User Preferences:"))
        assertTrue(block.contains("[3] Dinner at eight (from a chat message · msg-1234)"))
        assertTrue(block.contains("OMNI MEMORY (Auto-Injected)"))
    }

    @Test fun theBudgetDropsTheOldestAndSaysSo() {
        val preferences = (1L..10L).map { id -> snippet(id, "preference $id " + "x".repeat(600)) }
        val block = memoryContextBlock(emptyList(), preferences, emptyList(), maxChars = 4_000)!!
        assertTrue("the newest preference must be kept", block.contains("[1] preference 1"))
        assertFalse("the oldest preference must be dropped", block.contains("[10] preference 10"))
        assertTrue(block.contains("more saved memories are not shown here"))
        assertTrue("the block must respect the budget (${block.length})", block.length <= 4_000)
    }

    @Test fun oneHugeMemoryCannotBreakTheBudget() {
        val block = memoryContextBlock(
            projectRules = emptyList(),
            userPreferences = listOf(snippet(1, "y".repeat(3_900))),
            architectureNotes = emptyList(),
            maxChars = 4_000
        )!!
        assertTrue("the block must respect the budget (${block.length})", block.length <= 4_000)
        assertTrue("the block must stay closed", block.trimEnd().endsWith("--- END OMNI MEMORY ---"))
    }
}
