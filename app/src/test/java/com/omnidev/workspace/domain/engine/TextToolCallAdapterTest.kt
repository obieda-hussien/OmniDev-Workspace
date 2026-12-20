package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.*
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
import org.junit.Assert.*
import org.junit.Test

class TextToolCallAdapterTest {
    private val envelope = """{"omni_tool_call":{"name":"read_file","arguments":{"path":"a.kt"}}}"""
    private val loggedCall = """<omni_tool_call>{"name":"brain_recall_episodes","arguments":{"query":"git clone github repository","prefer_success":"true"}}</omni_tool_call>"""

    @Test fun `logged tagged envelope becomes a proposed call and stays out of final answers`() {
        val adapted = TextToolCallAdapter.adapt(CompletionResponse(loggedCall))
        val call = adapted.toolCalls.single()
        assertEquals("brain_recall_episodes", call.name)
        assertEquals("git clone github repository", call.arguments["query"])
        assertEquals("true", call.arguments["prefer_success"])
        assertNull(call.argumentError)
        assertTrue(call.textProtocol)
        assertEquals("", adapted.content)
        assertEquals("Before After", FinalAnswerSanitizer.clean("Before ${loggedCall}After", emptySequence()))
    }

    @Test fun `nested tagged envelope uses the existing validation`() {
        val call = TextToolCallAdapter.adapt(CompletionResponse("<omni_tool_call>$envelope</omni_tool_call>"))
            .toolCalls.single()
        assertEquals("read_file", call.name)
        assertNull(call.argumentError)
    }

    @Test fun `broken tag requests correction while prose never becomes a call`() {
        val broken = loggedCall.removeSuffix("</omni_tool_call>")
        val call = TextToolCallAdapter.adapt(CompletionResponse(broken)).toolCalls.single()
        assertEquals(TextToolCallAdapter.MALFORMED_ENVELOPE, call.argumentError)
        assertEquals("", FinalAnswerSanitizer.clean(broken, emptySequence()))
        for (prose in listOf("The omni_tool_call word is reserved.", "Example: $loggedCall", "$loggedCall is an example.")) {
            assertTrue(TextToolCallAdapter.adapt(CompletionResponse(prose)).toolCalls.isEmpty())
        }
    }

    @Test fun `exact whole response envelope becomes a proposed call`() {
        val adapted = TextToolCallAdapter.adapt(CompletionResponse(envelope))
        assertEquals("read_file", adapted.toolCalls.single().name)
        assertEquals("a.kt", adapted.toolCalls.single().arguments["path"])
        assertNull(adapted.toolCalls.single().argumentError)
    }
    @Test fun `model emitted envelope aliases and bare call objects become proposed calls`() {
        val cases = listOf(
            """{"omni_call":{"name":"read_file","arguments":{"path":"a.kt"}}}""",
            """{"omnitool/call":{"name":"read_file","arguments":{"path":"a.kt"}}}""",
            """{"tool_call":{"name":"read_file","arguments":{"path":"a.kt"}}}""",
            """{"name":"read_file","arguments":{"path":"a.kt"}}"""
        )
        cases.forEach { raw ->
            val call = TextToolCallAdapter.adapt(CompletionResponse(raw)).toolCalls.single()
            assertEquals("read_file", call.name)
            assertEquals("a.kt", call.arguments["path"])
            assertNull(call.argumentError)
        }
    }

    @Test fun `malformed near miss envelopes always request correction`() {
        val call = TextToolCallAdapter.adapt(CompletionResponse("""{"omni_call": }""")).toolCalls.single()
        assertEquals(TextToolCallAdapter.MALFORMED_ENVELOPE, call.argumentError)
    }

    @Test fun `whole response markdown fences with json label and whitespace are normalized`() {
        for (raw in listOf(
            "```json\n$envelope\n```",
            "```JSON\r\n$envelope\r\n```",
            "  ``` \n$envelope\n```  "
        )) {
            val call = TextToolCallAdapter.adapt(CompletionResponse(raw)).toolCalls.single()
            assertEquals("read_file", call.name)
            assertNull(call.argumentError)
        }
    }
    @Test fun `prose and ordinary JSON are never scanned for commands`() {
        for (raw in listOf("Example: $envelope", "Do this $envelope now", "{\"name\":\"delete_file\"}", "{broken}")) {
            assertTrue(TextToolCallAdapter.adapt(CompletionResponse(raw)).toolCalls.isEmpty())
        }
    }
    @Test fun `native call remains authoritative and provider metadata survives`() {
        val original = CompletionResponse(envelope, listOf(ToolCall("x", "web_search", emptyMap())))
        assertSame(original, TextToolCallAdapter.adapt(original))
    }
    @Test fun `malformed attempted envelope requests correction instead of becoming a final answer`() {
        for (raw in listOf("""{"omni_tool_call":broken}""", """{"omni_tool_call":null}""",
            """{"omni_tool_call":{"name":42,"arguments":{}}}""")) {
            assertNotNull(TextToolCallAdapter.adapt(CompletionResponse(raw)).toolCalls.single().argumentError)
        }
    }
    @Test fun `preflight asks for a complete text envelope when the adapter cannot recover a target`() {
        val definitions = listOf(
            ToolDefinition("discover_tools", "Find tools"),
            ToolDefinition("read_file", "Read a file", listOf(ToolParameter("path", "string", "Exact path")))
        )
        val preflight = ToolCallPreflight(definitions)
        val malformed = TextToolCallAdapter.adapt(
            CompletionResponse("""{"omni_tool_call":"private fixture"}""")
        ).toolCalls.single()

        val rejection = preflight.check(malformed)!!
        assertEquals("INVALID_TOOL_ARGUMENTS", rejection.classification)
        assertTrue(rejection.output.contains("""{"omni_tool_call":{"name":"exact_name","arguments":{}}}"""))
        assertFalse(rejection.output.contains("private fixture"))

        val corrected = TextToolCallAdapter.adapt(CompletionResponse(envelope)).toolCalls.single()
        assertNull(preflight.check(corrected))
        val native = preflight.check(ToolCall("native", "discover_tools", emptyMap(), argumentError = "bad object"))!!
        assertTrue(native.output.contains("""{} or {"query":"operation"}"""))
        assertFalse(native.output.contains("omni_tool_call"))
    }

    @Test fun `null arguments and extra envelope keys are refused by preflight`() {
        for (raw in listOf("""{"omni_tool_call":{"name":"erase","arguments":null}}""",
            """{"omni_tool_call":{"name":"erase","arguments":{},"confirmation":true}}""")) {
            assertNotNull(TextToolCallAdapter.adapt(CompletionResponse(raw)).toolCalls.single().argumentError)
        }
    }
    @Test fun `plain model history has observations and arguments without native roles`() {
        val history = ToolTextProtocol.messages(listOf(
            ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(ToolCall("1", "read_file", mapOf("path" to "a.kt")))),
            ChatMessage(MessageRole.TOOL, "", toolResults = listOf(ToolCallResult("1", "read_file", "value")))
        ))
        assertTrue(history.all { it.toolCalls.isEmpty() && it.toolResults.isEmpty() && it.role != MessageRole.TOOL })
        assertTrue(history.first().content.contains("""{"omni_tool_call":{"name":"read_file","arguments":{"path":"a.kt"}}}"""))
        assertFalse(history.first().content.contains("Submitted calls:"))
        assertTrue(history.last().content.contains("value"))
    }
    @Test fun `plain JSON answer with a name field is preserved unchanged`() {
        val raw = """{"name":"Ahmed","age":3}"""
        val response = CompletionResponse(raw)
        val adapted = TextToolCallAdapter.adapt(response)
        assertEquals(raw, adapted.content)
        assertTrue(adapted.toolCalls.isEmpty())
    }

    @Test fun `text protocol history serializes prior calls as canonical envelope`() {
        val history = ToolTextProtocol.messages(listOf(
            ChatMessage(MessageRole.ASSISTANT, "Checking the file.", toolCalls = listOf(
                ToolCall("text-1", "read_file", mapOf("path" to "a.kt"), textProtocol = true)
            ))
        ), textCallsOnly = true)

        val message = history.single()
        assertTrue(message.content.lineSequence().any { it.contains("""{"omni_tool_call" """.trimEnd()) })
        assertFalse(message.content.contains("Submitted calls:"))
    }

    @Test fun `text fallback never forges native tool calls and leaves real native metadata intact`() {
        val text = TextToolCallAdapter.adapt(CompletionResponse(envelope)).toolCalls.single()
        val native = ToolCall("native", "web_search", emptyMap(),
            extraContent = kotlinx.serialization.json.Json.parseToJsonElement("{\"signature\":\"opaque\"}") as kotlinx.serialization.json.JsonObject)
        val history = ToolTextProtocol.messages(listOf(
            ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(text)),
            ChatMessage(MessageRole.TOOL, "", toolResults = listOf(ToolCallResult(text.id, text.name, "file"))),
            ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(native)),
            ChatMessage(MessageRole.TOOL, "", toolResults = listOf(ToolCallResult("native", "web_search", "source")))
        ), textCallsOnly = true)
        assertTrue(history[0].toolCalls.isEmpty())
        assertEquals(MessageRole.USER, history[1].role)
        assertEquals(native.extraContent, history[2].toolCalls.single().extraContent)
        assertEquals(MessageRole.TOOL, history[3].role)
    }
}
