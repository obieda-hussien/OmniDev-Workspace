package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatPromptAssemblyTest {
    @Test fun `base plus two blocks keeps order one per line with no trailing newline`() {
        val result = ChatPromptAssembly.assemble("base", listOf("first", "second"))
        assertEquals("base\nfirst\nsecond", result)
        assertFalse(result.endsWith("\n"))
    }

    @Test fun `null and blank blocks are dropped and all-null returns just the base`() {
        assertEquals("base", ChatPromptAssembly.assemble("base", listOf(null, "", "   ", null)))
    }

    @Test fun `a block with surrounding whitespace is trimmed`() {
        assertEquals("base\nfirst\nsecond", ChatPromptAssembly.assemble("base", listOf("  first \n", "\tsecond ")))
    }
}
