package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every call used to carry the whole transcript, trimmed only once it filled the window, so the
 * seventh call of a simple task re-sent the six tool rounds before it and each step made the next one
 * slower and dearer. These pin the replacement: a bounded state per call - the opening turn, one
 * digest of the older rounds, the newest tool round intact - so the cost of a call does not depend on
 * how many calls came before it.
 */
class PerCallStateTest {
    private val request = "Open YouTube and search for the new Avengers film"

    private fun call(id: String) =
        ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(ToolCall(id, "read_file", mapOf("path" to "/tmp/$id"))))

    private fun result(id: String, output: String) =
        ChatMessage(MessageRole.TOOL, "", toolResults = listOf(ToolCallResult(id, "read_file", output)))

    /** A transcript shaped like a real run: the request, then one tool round per iteration. */
    private fun transcript(rounds: Int, outputChars: Int = 5_000): MutableList<ChatMessage> {
        val messages = mutableListOf(ChatMessage(MessageRole.USER, request))
        repeat(rounds) { i ->
            messages += call("c$i")
            messages += result("c$i", "output $i " + "x".repeat(outputChars))
        }
        return messages
    }

    private fun tokens(messages: List<ChatMessage>) = messages.sumOf { ContextCompressor.estimatedTokens(it) }

    @Test fun aCallIsBoundedWhateverTheNumberOfRounds() {
        val nine = tokens(ContextCompressor.perCallState(transcript(9)))
        val twenty = tokens(ContextCompressor.perCallState(transcript(20)))
        // The digest saturates at its own cap, so a run twice as long costs the same per call.
        assertTrue("9=$nine 20=$twenty", twenty <= nine * 1.1)
        assertTrue("20=$twenty", twenty < 6_000)
    }

    @Test fun theSeventhCallStopsPayingForTheRoundsBeforeIt() {
        val messages = transcript(0)
        val state = mutableListOf<Int>()
        val replayed = mutableListOf<Int>()
        repeat(7) { i ->
            state += tokens(ContextCompressor.perCallState(messages))
            replayed += tokens(ContextCompressor.trim(messages, 1_000_000))
            messages += call("c$i")
            messages += result("c$i", "output $i " + "x".repeat(5_000))
        }
        // The replayed transcript grows with every round; the state grows only until its digest fills.
        assertTrue("state=$state", state.last() <= state[1] * 2)
        assertTrue("state=$state replayed=$replayed", state.last() * 3 < replayed.last())
        assertTrue("state=$state replayed=$replayed", state.sum() < replayed.sum() / 2)
    }

    @Test fun theNewestToolRoundSurvivesIntact() {
        val transcript = transcript(4)
        val state = ContextCompressor.perCallState(transcript)
        val lastCall = state.filter { it.role == MessageRole.ASSISTANT && it.toolCalls.isNotEmpty() }.last()
        val lastResult = state.filter { it.role == MessageRole.TOOL }.last()
        assertEquals("c3", lastCall.toolCalls.single().id)
        assertEquals("c3", lastResult.toolResults.single().toolCallId)
        assertEquals(5_000 + "output 3 ".length, lastResult.toolResults.single().output.length)
        // A tool call and its result stay adjacent, which is what a provider requires.
        assertTrue(state.indexOf(lastResult) == state.indexOf(lastCall) + 1)
    }

    @Test fun olderRoundsBecomeADigestThatStillNamesThem() {
        val state = ContextCompressor.perCallState(transcript(5))
        val block = state.single { it.role == MessageRole.SYSTEM && it.content.startsWith("[COMPACTED HISTORY") }
        assertTrue(block.content, block.content.contains("read_file"))
        assertTrue(block.content, block.content.contains("/tmp/c0"))
        assertTrue(block.content, block.content.contains("/tmp/c3"))
        assertFalse(block.content, block.content.contains("x".repeat(2_000)))
        // The dropped rounds are gone as messages; only their digest remains.
        assertEquals(1, state.count { it.role == MessageRole.TOOL })
    }

    /**
     * A digest that kept its own beginning would freeze on the first rounds it ever dropped: the new
     * material would be appended after a full window and then cut off the end, and a long run would be
     * told it was looking at a summary of rounds it had never seen.
     */
    @Test fun theDigestSlidesToTheNewestRounds() {
        val block = ContextCompressor.perCallState(transcript(20))
            .single { it.role == MessageRole.SYSTEM && it.content.startsWith("[COMPACTED HISTORY") }
        assertTrue(block.content, block.content.contains("/tmp/c18"))
        assertFalse(block.content, block.content.contains("/tmp/c0"))
        assertTrue(block.content, block.content.contains("characters of older history omitted"))
        // It says how much it left out, so the model can tell a small gap from a large one.
        assertTrue("block=${block.content.length}", block.content.length < 4_600)
    }

    @Test fun theOpeningRequestIsStillThere() {
        val state = ContextCompressor.perCallState(transcript(6))
        assertEquals(1, state.count { it.role == MessageRole.USER && it.content == request })
    }

    @Test fun aShortRunIsLeftAlone() {
        val transcript = transcript(1)
        assertEquals(transcript, ContextCompressor.perCallState(transcript))
    }

    @Test fun theLedgerBlockIsNeverDropped() {
        val transcript = transcript(5)
        transcript.add(1, ChatMessage(MessageRole.SYSTEM, "[RUN LEDGER — real tool results]\n#1 ok"))
        val state = ContextCompressor.perCallState(transcript)
        assertTrue(state.any { it.role == MessageRole.SYSTEM && it.content.startsWith("[RUN LEDGER") })
    }
}
