package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.*
import org.junit.Assert.*
import org.junit.Test

class ToolCallPreflightTest {
    private val guard = ToolCallPreflight(listOf(ToolDefinition("edit", "Edit", listOf(
        ToolParameter("action", "string", "Action", allowedValues = listOf("read", "write")),
        ToolParameter("path", "string", "Path"),
        ToolParameter("content", "string", "Content", false, requiredForActions = listOf("write")),
        ToolParameter("count", "integer", "Count", false),
        ToolParameter("enabled", "boolean", "Flag", false),
        ToolParameter("ratio", "number", "Ratio", false),
        ToolParameter("payload", "object", "Payload", false),
        ToolParameter("items", "array", "Items", false)
    ))))
    private fun call(args: Map<String, String> = emptyMap(), name: String = "edit") = ToolCall("1", name, args)
    private val read = mapOf("action" to "read", "path" to "a")

    @Test fun `typo hints never turn invalid tool calls into execution`() {
        val guard = ToolCallPreflight(listOf(ToolDefinition("github_manager", "GitHub", listOf(
            ToolParameter("action", "string", "Action"), ToolParameter("repo", "string", "Repository")
        ))))
        val wrongName = guard.check(ToolCall("n", "github_managr", mapOf("action" to "get_repo")))
        assertEquals("TOOL_NOT_EXPOSED", wrongName?.classification)
        assertTrue(wrongName!!.output.contains("github_manager"))
        val wrongKey = guard.check(ToolCall("p", "github_manager", mapOf("action" to "get_repo", "rep" to "x")))
        assertEquals("INVALID_TOOL_ARGUMENTS", wrongKey?.classification)
        assertTrue(wrongKey!!.output.contains("repo"))
    }

    @Test fun `invented and case changed names are refused`() {
        assertEquals("TOOL_NOT_EXPOSED", guard.check(call(read, "Edit"))?.classification)
        assertNotNull(guard.check(call(read, "delete_everything")))
    }
    @Test fun `missing and extra keys are refused`() {
        assertNotNull(guard.check(call(mapOf("path" to "a"))))
        assertNotNull(guard.check(call(read + ("Path" to "b"))))
    }
    @Test fun `explicit action enum prevents invented operations`() {
        assertNotNull(guard.check(call(read + ("action" to "delete"))))
        assertNotNull(guard.check(call(read + ("action" to ""))))
        assertNull(guard.check(call(read)))
    }
    @Test fun `a declared action is accepted in the case and spacing the tools normalize away`() {
        // Every action-taking tool lowercases and trims before dispatch, so these calls worked before the action
        // list was declared; preflight must not become the thing that refuses them.
        assertNull(guard.check(call(read + ("action" to "READ"))))
        assertNull(guard.check(call(read + ("action" to " read "))))
        assertNotNull(guard.check(call(read + ("action" to "delete"))))
    }
    @Test fun `a case variant of an action still needs that action's parameters`() {
        // Otherwise "WRITE" would skip the requirement that "write" carries, which is the worse half of the bug.
        val refused = guard.check(call(read + ("action" to "WRITE")))
        assertNotNull(refused)
        assertTrue(refused!!.output.contains("content"))
        assertNull(guard.check(call(read + mapOf("action" to "WRITE", "content" to "x"))))
    }
    @Test fun `action dependent parameters are required but empty file content remains valid`() {
        assertNotNull(guard.check(call(read + ("action" to "write"))))
        assertNull(guard.check(call(read + mapOf("action" to "write", "content" to ""))))
    }
    @Test fun `numeric boolean and container types are checked`() {
        for ((key, value) in listOf("count" to "1.2", "enabled" to "yes", "ratio" to "NaN", "payload" to "[]", "items" to "{}")) {
            assertNotNull(key, guard.check(call(read + (key to value))))
        }
        assertNull(guard.check(call(read + mapOf("count" to "2", "enabled" to "true", "ratio" to "0.5", "payload" to "{}", "items" to "[]"))))
    }
    @Test fun `decode errors cannot become zero argument calls`() {
        val zero = ToolCallPreflight(listOf(ToolDefinition("erase", "Erase")))
        assertEquals(
            "INVALID_TOOL_ARGUMENTS",
            zero.check(ToolCall("1", "erase", emptyMap(), argumentError = "Invalid JSON"))?.classification
        )
    }
    @Test fun `invalid member blocks every call in batch`() {
        val results = guard.checkBatch(listOf(call(read), call(read, "invented").copy(id = "2")))
        assertTrue(results.all { it?.isError == true })
        assertEquals("BATCH_PREFLIGHT_BLOCKED", results[0]?.classification)
    }
    @Test fun `duplicate mutations and ids are rejected`() {
        assertTrue(guard.checkBatch(listOf(call(read), call(read))).all { it != null })
        assertTrue(guard.checkBatch(listOf(call(read), call(read).copy(id = "2"))).all { it != null })
    }
    @Test fun `identical duplicate contracts are harmless but conflicting contracts fail closed`() {
        val schema = ToolDefinition("read_file", "Read", listOf(ToolParameter("path", "string", "Path")))
        val request = call(mapOf("path" to "a"), "read_file")
        assertNull(ToolCallPreflight(listOf(schema, schema.copy())).check(request))
        val conflicting = schema.copy(parameters = listOf(ToolParameter("url", "string", "URL")))
        assertEquals("AMBIGUOUS_TOOL_CONTRACT", ToolCallPreflight(listOf(schema, conflicting)).check(request)?.classification)
    }
    @Test fun `omitted null cannot satisfy a required argument`() {
        val decoded = com.omnidev.workspace.data.model.ToolArgumentCodec.decode("""{"action":"read","path":null}""")
        assertNull(decoded.error)
        assertNotNull(guard.check(call(decoded.arguments)))
    }
    @Test fun `malformed_read_does_not_block_an_independent_valid_read`() {
        val readGuard = ToolCallPreflight(listOf(ToolDefinition("read_file", "Read", listOf(
            ToolParameter("path", "string", "Path"),
            ToolParameter("format", "string", "Format", required = true)
        ))))
        val results = readGuard.checkBatch(listOf(
            ToolCall("bad", "read_file", mapOf("path" to "broken")),
            ToolCall("good", "read_file", mapOf("path" to "A.txt", "format" to "text"))
        ))
        assertEquals("INVALID_TOOL_ARGUMENTS", results[0]?.classification)
        assertNull(results[1])
    }

    @Test fun `oversized batch is rejected`() {
        assertTrue(guard.checkBatch((1..9).map { call(read).copy(id = "$it") }).all { it != null })
    }
}
