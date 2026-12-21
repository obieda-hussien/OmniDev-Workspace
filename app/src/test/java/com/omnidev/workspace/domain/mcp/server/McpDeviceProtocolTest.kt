package com.omnidev.workspace.domain.mcp.server

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The MCP contract on its own: framing, the three tools, dispatch and error shapes. */
class McpDeviceProtocolTest {

    private val json = Json { ignoreUnknownKeys = true }

    private class FakeDevice : DeviceActions {
        val calls = mutableListOf<String>()

        override suspend fun observe(arguments: JsonObject): DeviceActions.Outcome {
            calls += "observe"
            return DeviceActions.Outcome(true, buildJsonObject { put("ok", true); put("screen", "Settings") })
        }

        override suspend fun act(arguments: JsonObject): DeviceActions.Outcome {
            calls += "act"
            return DeviceActions.Outcome.failed("ACTIONS_DISABLED", "off", receipt = "action=click")
        }

        override suspend fun verify(arguments: JsonObject): DeviceActions.Outcome {
            calls += "verify"
            return DeviceActions.Outcome(true, buildJsonObject { put("ok", true) })
        }
    }

    private suspend fun call(id: Int, method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
        val line = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }.toString()
        val reply = McpDeviceProtocol.handle(line, FakeDevice()) ?: error("no reply for $method")
        return json.parseToJsonElement(reply).jsonObject
    }

    @Test fun `initialize echoes a supported protocol version`() = runTest {
        val reply = call(1, "initialize", buildJsonObject { put("protocolVersion", "2025-06-18") })
        val result = reply["result"]!!.jsonObject
        assertEquals("2025-06-18", result["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("omni-device", result["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test fun `initialize refuses a protocol this server does not speak`() = runTest {
        val reply = call(1, "initialize", buildJsonObject { put("protocolVersion", "1999-01-01") })
        assertTrue(reply["error"]!!.jsonObject["message"]!!.jsonPrimitive.content.contains("Unsupported MCP protocol"))
    }

    @Test fun `tools list is exactly the three device tools`() = runTest {
        val tools = call(1, "tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(
            listOf(McpDeviceProtocol.TOOL_OBSERVE, McpDeviceProtocol.TOOL_ACT, McpDeviceProtocol.TOOL_VERIFY),
            tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        )
        val act = tools.map { it.jsonObject }.single { it["name"]!!.jsonPrimitive.content == McpDeviceProtocol.TOOL_ACT }
        val required = act["inputSchema"]!!.jsonObject["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(required.contains("action"))
        assertTrue(required.contains("postcondition"))
    }

    @Test fun `a tool call is dispatched and its failure reaches the client`() = runTest {
        val device = FakeDevice()
        val line = buildJsonObject {
            put("jsonrpc", "2.0"); put("id", 7); put("method", "tools/call")
            put("params", buildJsonObject {
                put("name", McpDeviceProtocol.TOOL_ACT)
                put("arguments", buildJsonObject { put("action", "click") })
            })
        }.toString()
        val reply = json.parseToJsonElement(McpDeviceProtocol.handle(line, device)!!).jsonObject
        val result = reply["result"]!!.jsonObject
        assertEquals(listOf("act"), device.calls)
        assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean())
        val body = result["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(body.contains("ACTIONS_DISABLED"))
    }

    @Test fun `observe and verify reach their own tools`() = runTest {
        val device = FakeDevice()
        for (name in listOf(McpDeviceProtocol.TOOL_OBSERVE, McpDeviceProtocol.TOOL_VERIFY)) {
            val line = buildJsonObject {
                put("jsonrpc", "2.0"); put("id", 1); put("method", "tools/call")
                put("params", buildJsonObject { put("name", name); put("arguments", JsonObject(emptyMap())) })
            }.toString()
            McpDeviceProtocol.handle(line, device)
        }
        assertEquals(listOf("observe", "verify"), device.calls)
    }

    @Test fun `a notification owes no reply`() = runTest {
        val line = buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }.toString()
        assertNull(McpDeviceProtocol.handle(line, FakeDevice()))
    }

    @Test fun `an unknown method is a JSON-RPC error, not a tool failure`() = runTest {
        val reply = call(1, "resources/list")
        assertEquals(-32601, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun `malformed input is a parse error`() = runTest {
        val reply = json.parseToJsonElement(McpDeviceProtocol.handle("not json", FakeDevice())!!).jsonObject
        assertEquals(-32700, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertFalse(reply.containsKey("result"))
    }
}
