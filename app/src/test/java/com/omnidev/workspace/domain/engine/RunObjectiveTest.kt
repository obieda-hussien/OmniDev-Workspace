package com.omnidev.workspace.domain.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A refusal names the run's own objective. The element is the only thing that can carry it, so these
 * tests are about the carrier: that a tool reading the context sees it, and that two runs never swap.
 */
class RunObjectiveTest {

    /** Stands in for a tool that reports a refusal: the only thing it needs is the coroutine context. */
    private suspend fun objectiveAsTheToolSeesIt(): String? =
        RunObjective.textIn(currentCoroutineContext())

    @Test
    fun `the element reaches a tool that reads the context`() = runBlocking {
        val seen = withRunObjective("Reply «تمام» to the agreed test chat") {
            delay(1)
            objectiveAsTheToolSeesIt()
        }
        assertEquals("Reply «تمام» to the agreed test chat", seen)
    }

    @Test
    fun `two parallel runs never see each other's objective`() = runBlocking(Dispatchers.Default) {
        val results = (1..32).map { index ->
            async {
                withRunObjective("objective $index") {
                    // Stagger the reads so the runs are genuinely interleaved, not sequential.
                    delay((32 - index).toLong())
                    objectiveAsTheToolSeesIt()
                }
            }
        }.awaitAll()
        assertEquals((1..32).map { "objective $it" }, results)
    }

    @Test
    fun `without the element a tool still reads nothing`() = runBlocking {
        assertNull(objectiveAsTheToolSeesIt())
        assertNull(withRunObjective("   \n\t ") { objectiveAsTheToolSeesIt() })
    }

    @Test
    fun `an objective is one capped line`() {
        val element = RunObjective.of("  delete \n the   oldest\tfile " + "x".repeat(400))!!
        assertTrue(element.text.startsWith("delete the oldest file "))
        assertEquals(RunObjective.MAX_LENGTH, element.text.length)
        assertFalse(element.text.contains('\n'))
        assertNull(RunObjective.of("   "))
        assertNull(RunObjective.of(null))
    }
}
