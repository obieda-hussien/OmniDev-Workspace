package com.omnidev.workspace.domain.mcp.server

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The MCP side of the device bridge: JSON-RPC over newline-delimited JSON, three tools, no transport
 * and no Android types, so the whole contract is proved by unit tests.
 *
 * The three tools exist instead of one per `semantic_ui` action because the postcondition is the point:
 * [TOOL_ACT] is the only tool that can change the device and its goal is a required field, so an
 * outside agent cannot act without saying what success looks like.
 */
object McpDeviceProtocol {

    const val VERSION = "2025-06-18"
    val SUPPORTED = setOf("2025-06-18", "2025-03-26", "2024-11-05")

    const val TOOL_OBSERVE = "device_observe"
    const val TOOL_ACT = "device_act"
    const val TOOL_VERIFY = "device_verify"

    /** The bridge's own handshake. Not MCP: it runs before any MCP message and is never seen by a client. */
    const val AUTH_METHOD = "omni/auth"

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private const val PARSE_ERROR = -32700
    private const val INVALID_REQUEST = -32600
    private const val METHOD_NOT_FOUND = -32601
    private const val INVALID_PARAMS = -32602

    fun tools(): List<JsonObject> = listOf(
        buildJsonObject {
            put("name", TOOL_OBSERVE)
            put("description",
                "Read the phone's screen as text: the active package and activity, a summary, and the " +
                    "interactive nodes with the ids that device_act takes. Reads only.")
            putJsonObject("inputSchema") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("full") {
                        put("type", "boolean")
                        put("description", "true returns the whole parsed tree instead of the summary.")
                    }
                }
            }
        },
        buildJsonObject {
            put("name", TOOL_ACT)
            put("description",
                "Perform one action on the phone and prove it reached the goal you declare. " +
                    "The runtime checks the goal against a fresh screen and returns the comparison; a goal " +
                    "that already holds before the action is refused. There is no retry: if the goal is not " +
                    "observed, read the screen before deciding what to do next.")
            putJsonObject("inputSchema") {
                put("type", "object")
                putJsonArray("required") { add(JsonPrimitive("action")); add(JsonPrimitive("postcondition")) }
                putJsonObject("properties") {
                    putJsonObject("action") {
                        put("type", "string")
                        put("enum", buildJsonArray { DeviceSurface.ACTIONS.forEach { add(JsonPrimitive(it)) } })
                    }
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Node id from device_observe, for click, long_click and type.")
                    }
                    putJsonObject("text") { put("type", "string"); put("description", "Text for type.") }
                    putJsonObject("x") { put("type", "integer"); put("description", "X for tap_xy.") }
                    putJsonObject("y") { put("type", "integer"); put("description", "Y for tap_xy.") }
                    putJsonObject("direction") { put("type", "string"); put("description", "forward, backward, up, down, left or right.") }
                    putJsonObject("postcondition") {
                        put("type", "object")
                        put("description",
                            "What must be true afterwards. Exactly one key: {\"appears\":\"text\"}, " +
                                "{\"disappears\":\"text\"}, or {\"node_state\":{\"node_id\":\"N3\",\"state\":\"checked\"}}.")
                    }
                }
            }
        },
        buildJsonObject {
            put("name", TOOL_VERIFY)
            put("description",
                "Check a goal against the current screen without acting, using the same evaluator and the " +
                    "same verdict shape as device_act.")
            putJsonObject("inputSchema") {
                put("type", "object")
                putJsonArray("required") { add(JsonPrimitive("postcondition")) }
                putJsonObject("properties") {
                    putJsonObject("postcondition") {
                        put("type", "object")
                        put("description", "The same three goal shapes as device_act.")
                    }
                }
            }
        }
    )

    /**
     * One request line in, one response line out, or null when the message is a notification and owes
     * no reply. [device] runs the tools; this function owns framing, dispatch and error shapes only.
     */
    suspend fun handle(line: String, device: DeviceActions): String? {
        val request = try {
            json.parseToJsonElement(line).jsonObject
        } catch (_: Exception) {
            return errorResponse(null, PARSE_ERROR, "The request was not a JSON object.")
        }
        val id = request["id"]
        val method = (request["method"] as? JsonPrimitive)?.contentOrNull
        if (method.isNullOrBlank()) {
            return if (id == null) null else errorResponse(id, INVALID_REQUEST, "Every request needs a method.")
        }
        if (id == null) return null // a notification: notifications/initialized and friends owe nothing

        val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
        val result = when (method) {
            "initialize" -> {
                val requested = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
                if (requested != null && requested !in SUPPORTED) {
                    return errorResponse(id, INVALID_PARAMS, "Unsupported MCP protocol '$requested'; this server speaks $VERSION.")
                }
                buildJsonObject {
                    put("protocolVersion", requested ?: VERSION)
                    putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
                    putJsonObject("serverInfo") { put("name", "omni-device"); put("version", "1.0") }
                    put("instructions",
                        "This server drives an Android phone. Observe before acting, declare a goal on every " +
                            "action, and treat a goal that was not observed as unfinished rather than as a failed call.")
                }
            }
            "ping" -> JsonObject(emptyMap())
            "tools/list" -> buildJsonObject { put("tools", buildJsonArray { tools().forEach { add(it) } }) }
            "tools/call" -> callTool(params, device)
            else -> return errorResponse(id, METHOD_NOT_FOUND, "Unknown method '$method'.")
        }
        return buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString()
    }

    private suspend fun callTool(params: JsonObject, device: DeviceActions): JsonObject {
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val outcome = when (name) {
            TOOL_OBSERVE -> device.observe(arguments)
            TOOL_ACT -> device.act(arguments)
            TOOL_VERIFY -> device.verify(arguments)
            else -> DeviceActions.Outcome.failed("UNKNOWN_TOOL", "Unknown tool '$name'.")
        }
        return buildJsonObject {
            putJsonArray("content") {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", outcome.body.toString())
                })
            }
            put("isError", !outcome.ok)
        }
    }

    fun errorResponse(id: kotlinx.serialization.json.JsonElement?, code: Int, message: String): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id) else put("id", kotlinx.serialization.json.JsonNull)
            putJsonObject("error") { put("code", code); put("message", message) }
        }.toString()
}
