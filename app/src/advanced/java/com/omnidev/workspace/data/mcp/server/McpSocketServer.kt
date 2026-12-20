package com.omnidev.workspace.data.mcp.server

import android.net.LocalServerSocket
import android.net.LocalSocket
import com.omnidev.workspace.domain.mcp.server.DeviceActions
import com.omnidev.workspace.domain.mcp.server.McpDeviceProtocol
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The device side of the bridge: an abstract Unix socket that exists only while the user's toggle is on.
 *
 * It is not a TCP port and it is not reachable over any network. A computer reaches it through
 * `adb forward tcp:127.0.0.1:<port> localabstract:<socketName>`, which creates the only port involved
 * and does so on the computer's loopback. The first line on the socket must be the bridge's own
 * `omni/auth` handshake carrying the token; without it the connection is closed before any MCP message.
 */
class McpSocketServer(
    private val socketName: String,
    private val token: String,
    private val device: DeviceActions,
    private val onClientChanged: (String?) -> Unit,
    private val onCall: (tool: String, action: String, verdict: String, receipt: String?) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var server: LocalServerSocket? = null
    @Volatile private var running = false
    private var acceptThread: Thread? = null

    fun start() {
        if (running) return
        server = LocalServerSocket(socketName)
        running = true
        acceptThread = thread(name = "omni-mcp-accept", isDaemon = true) { acceptLoop() }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        acceptThread = null
        onClientChanged(null)
    }

    private fun acceptLoop() {
        val local = server ?: return
        while (running) {
            val client = try {
                local.accept()
            } catch (_: Exception) {
                break
            }
            try {
                serveClient(client)
            } catch (_: Exception) {
                // A dropped client is not a server failure: the next accept keeps the bridge alive.
            } finally {
                runCatching { client.close() }
                onClientChanged(null)
            }
        }
    }

    private fun serveClient(client: LocalSocket) {
        val reader = BufferedReader(InputStreamReader(client.inputStream, Charsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(client.outputStream, Charsets.UTF_8))
        val authLine = reader.readLine() ?: return
        val auth = authenticate(authLine)
        if (auth == null) {
            writer.write(McpDeviceProtocol.errorResponse(null, -32001, "Unauthorized."))
            writer.newLine()
            writer.flush()
            return
        }
        writer.write(
            buildJsonObject {
                put("jsonrpc", "2.0")
                if (auth.id != null) put("id", auth.id) else put("id", JsonNull)
                put("result", buildJsonObject {
                    put("ok", true)
                    put("server", "omni-device")
                    put("version", McpDeviceProtocol.VERSION)
                })
            }.toString()
        )
        writer.newLine()
        writer.flush()
        onClientChanged(auth.client)

        while (running) {
            val line = reader.readLine() ?: break
            val reply = runBlocking { McpDeviceProtocol.handle(line, device) } ?: continue
            writer.write(reply)
            writer.newLine()
            writer.flush()
            logCall(line, reply)
        }
    }

    private data class Auth(val id: JsonElement?, val client: String)

    private fun authenticate(line: String): Auth? {
        val request = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return null
        val method = (request["method"] as? JsonPrimitive)?.contentOrNull
        if (method != McpDeviceProtocol.AUTH_METHOD) return null
        val params = request["params"] as? JsonObject ?: return null
        val presented = (params["token"] as? JsonPrimitive)?.contentOrNull ?: return null
        if (!MessageDigest.isEqual(presented.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))) return null
        val client = (params["client"] as? JsonPrimitive)?.contentOrNull?.trim()?.take(40)
            ?.takeIf { it.isNotEmpty() } ?: "computer"
        return Auth(request["id"], client)
    }

    /** One log line per call: tool, action, verdict and the receipt. Screen content is never logged. */
    private fun logCall(requestLine: String, replyLine: String) {
        val request = runCatching { json.parseToJsonElement(requestLine).jsonObject }.getOrNull() ?: return
        val params = request["params"] as? JsonObject ?: return
        val tool = (params["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val arguments = params["arguments"] as? JsonObject
        val action = (arguments?.get("action") as? JsonPrimitive)?.contentOrNull ?: "-"
        val reply = runCatching { json.parseToJsonElement(replyLine).jsonObject }.getOrNull() ?: return
        val result = reply["result"] as? JsonObject
        val isError = (result?.get("isError") as? JsonPrimitive)?.contentOrNull?.toBoolean() == true
        val text = ((result?.get("content") as? JsonArray)?.firstOrNull() as? JsonObject)
            ?.get("text")?.let { (it as? JsonPrimitive)?.contentOrNull }
        val body = text?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val receipt = (body?.get("receipt") as? JsonPrimitive)?.contentOrNull
        val verdict = when {
            result == null -> "error"
            isError -> (body?.get("error") as? JsonPrimitive)?.contentOrNull ?: "ERROR"
            else -> "ok"
        }
        onCall(tool, action, verdict, receipt)
    }
}
