package com.omnidev.workspace.data.mcp

import com.omnidev.workspace.data.tools.ToolDefinition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An MCP tool is a mutation unless its own schema says otherwise.
 *
 * `ChatToolLoop` used to treat every connected-service tool as a mutation, so a read-only MCP tool
 * that timed out reported `MUTATION_OUTCOME_UNKNOWN` and could not be retried. The fix reads the
 * protocol's `annotations.readOnlyHint`, and these tests pin the two things that decide behaviour:
 * the hint is read from the right place, and its absence means false.
 */
class McpReadOnlyHintTest {

    private fun tool(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `a tool that says it reads is read-only`() {
        assertTrue(
            StreamableMcpConnection.readOnlyHint(
                tool("""{"name":"search","annotations":{"readOnlyHint":true}}""")
            )
        )
    }

    @Test
    fun `a tool that says it writes is not read-only`() {
        assertFalse(
            StreamableMcpConnection.readOnlyHint(
                tool("""{"name":"send","annotations":{"readOnlyHint":false}}""")
            )
        )
    }

    @Test
    fun `a tool with no annotations is not read-only`() {
        assertFalse(
            "Absent must mean mutation, or a write that timed out would be retried as if it were a read",
            StreamableMcpConnection.readOnlyHint(tool("""{"name":"send"}"""))
        )
    }

    @Test
    fun `annotations without the hint are not read-only`() {
        assertFalse(
            StreamableMcpConnection.readOnlyHint(
                tool("""{"name":"send","annotations":{"title":"Send a message"}}""")
            )
        )
    }

    @Test
    fun `a tool definition defaults to not read-only`() {
        assertFalse(
            "A definition that does not say must not be treated as a read",
            ToolDefinition("mcp_server_tool", "does something").readOnly
        )
    }
}
