package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only a genuinely empty answer counts toward the stop.
 *
 * An answer with words that the finish gate refused, and an answer that asked for a tool, are both
 * progress: the run acts on them or asks for better. Counting them would kill long legitimate runs,
 * so they reset the count instead.
 */
class EmptyAnswerBoundTest {

    @Test
    fun threeEmptyAnswersInARowStopTheRun() {
        val bound = EmptyAnswerBound(3)
        assertFalse(bound.record(hasContent = false, toolCalls = 0))
        assertFalse(bound.record(hasContent = false, toolCalls = 0))
        assertTrue(bound.record(hasContent = false, toolCalls = 0))
        assertEquals(3, bound.count())
    }

    @Test
    fun anAnswerWithWordsResetsTheCount() {
        val bound = EmptyAnswerBound(3)
        bound.record(hasContent = false, toolCalls = 0)
        bound.record(hasContent = false, toolCalls = 0)
        assertFalse("a refused draft is not an empty answer", bound.record(hasContent = true, toolCalls = 0))
        assertEquals(0, bound.count())
        assertFalse(bound.record(hasContent = false, toolCalls = 0))
        assertFalse(bound.record(hasContent = false, toolCalls = 0))
    }

    @Test
    fun aToolCallResetsTheCount() {
        val bound = EmptyAnswerBound(3)
        bound.record(hasContent = false, toolCalls = 0)
        bound.record(hasContent = false, toolCalls = 0)
        assertFalse(bound.record(hasContent = false, toolCalls = 1))
        assertEquals(0, bound.count())
    }

    @Test
    fun anAnswerWithBothWordsAndACallIsProgress() {
        val bound = EmptyAnswerBound(3)
        assertFalse(bound.record(hasContent = true, toolCalls = 2))
        assertEquals(0, bound.count())
    }
}
