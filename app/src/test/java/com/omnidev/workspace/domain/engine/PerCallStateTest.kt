package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every call used to carry the whole transcript, trimmed only once it filled the window, so the
 * seventh call of a simple task re-sent the six tool rounds before it and each step made the next one
 * slower and dearer.
 *
 * These pin the replacement: a bounded state per call that keeps every round's identity. The first
 * shape of it dropped whole rounds and broke multi-step work - a worker that could no longer see its
 * own earlier write issued the write again - so the rounds behind the newest keep their call and
 * result with the output cut to a line, and only the rounds furthest back fold into one digest.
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
        val twenty = tokens(ContextCompressor.perCallState(transcript(20)))
        val thirty = tokens(ContextCompressor.perCallState(transcript(30)))
        // The stub window and the digest both saturate, so a run half again as long costs the same per call.
        assertTrue("20=$twenty 30=$thirty", thirty <= twenty * 1.1)
        assertTrue("30=$thirty", thirty < 6_000)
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
        // The replayed transcript grows with every round; the state grows only until its windows fill.
        assertTrue("state=$state", state.last() <= state[1] * 2)
        assertTrue("state=$state replayed=$replayed", state.last() * 3 < replayed.last())
        assertTrue("state=$state replayed=$replayed", state.sum() < replayed.sum() / 2)
    }

    @Test fun theNewestToolRoundSurvivesIntact() {
        val state = ContextCompressor.perCallState(transcript(4))
        val lastCall = state.filter { it.role == MessageRole.ASSISTANT && it.toolCalls.isNotEmpty() }.last()
        val lastResult = state.filter { it.role == MessageRole.TOOL }.last()
        assertEquals("c3", lastCall.toolCalls.single().id)
        assertEquals("c3", lastResult.toolResults.single().toolCallId)
        assertEquals(5_000 + "output 3 ".length, lastResult.toolResults.single().output.length)
        // A tool call and its result stay adjacent, which is what a provider requires.
        assertTrue(state.indexOf(lastResult) == state.indexOf(lastCall) + 1)
    }

    /**
     * The rounds behind the newest keep their tool and their result, cut to a line. Dropping them
     * instead is what let a worker repeat a write it had already made: the request no longer showed it.
     */
    @Test fun everyRoundKeepsItsToolAndItsResult() {
        val state = ContextCompressor.perCallState(transcript(6))
        val results = state.filter { it.role == MessageRole.TOOL }.flatMap { it.toolResults }
        assertEquals(6, results.size)
        assertTrue(results.all { it.toolName == "read_file" })
        assertEquals(6, results.map { it.toolCallId }.distinct().size)
        // Only the newest keeps its full output; the rest say what they were and how much was cut.
        assertTrue(results.dropLast(1).all { it.output.length < 300 })
        assertTrue(results.dropLast(1).all { it.output.contains("chars omitted") })
        assertEquals(5_000 + "output 5 ".length, results.last().output.length)
    }

    @Test fun theRoundsFurthestBackFoldIntoOneBoundedDigest() {
        val state = ContextCompressor.perCallState(transcript(30))
        val block = state.single { it.role == MessageRole.SYSTEM && it.content.startsWith("[COMPACTED HISTORY") }
        assertTrue(block.content, block.content.contains("RESULT read_file"))
        assertTrue(block.content, block.content.contains("characters of older history omitted"))
        assertTrue("block=${block.content.length}", block.content.length < 2_600)
        // The rounds just behind the newest are still there as messages, not folded away.
        assertTrue(state.any { it.role == MessageRole.ASSISTANT && it.toolCalls.any { c -> c.arguments["path"] == "/tmp/c28" } })
        // Continuity: the round immediately behind the stub window must be named by the digest. A gap
        // exactly there is the "my own write vanished" failure one level out.
        assertTrue(block.content, block.content.contains("/tmp/c16"))
    }

    /**
     * The regression that cost a red build: a worker wrote a file, read it back, and could no longer
     * see the write, so it wrote again. The write and its receipt have to survive into the later calls.
     */
    @Test fun aWriteStaysVisibleToTheReadsAfterIt() {
        val messages = mutableListOf<ChatMessage>(ChatMessage(MessageRole.USER, request))
        messages += ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(ToolCall("w0", "write_file", mapOf("path" to "/tmp/Source.kt"))))
        messages += ChatMessage(MessageRole.TOOL, "", toolResults = listOf(ToolCallResult("w0", "write_file", "Wrote 1204 bytes to /tmp/Source.kt")))
        repeat(2) { i ->
            messages += ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(ToolCall("r$i", "read_file", mapOf("path" to "/tmp/Source.kt"))))
            messages += ChatMessage(MessageRole.TOOL, "", toolResults = listOf(ToolCallResult("r$i", "read_file", "source " + "y".repeat(5_000))))
        }
        val state = ContextCompressor.perCallState(messages)
        val calls = state.flatMap { it.toolCalls }
        val results = state.flatMap { it.toolResults }
        assertTrue(calls.toString(), calls.any { it.name == "write_file" && it.arguments["path"] == "/tmp/Source.kt" })
        assertTrue(results.toString(), results.any { it.toolName == "write_file" && it.output.contains("1204 bytes") })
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
        val transcript = transcript(30)
        transcript.add(1, ChatMessage(MessageRole.SYSTEM, "[RUN LEDGER — real tool results]\n#1 ok"))
        val state = ContextCompressor.perCallState(transcript)
        assertTrue(state.any { it.role == MessageRole.SYSTEM && it.content.startsWith("[RUN LEDGER") })
    }
}
