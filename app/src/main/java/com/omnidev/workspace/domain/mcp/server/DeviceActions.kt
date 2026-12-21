package com.omnidev.workspace.domain.mcp.server

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The device behind the MCP tools. Implemented by the accessibility-backed surface in the app and faked
 * in tests, so the protocol never depends on Android.
 */
interface DeviceActions {

    /** One tool outcome: what the outside agent sees, already shaped as MCP content. */
    data class Outcome(val ok: Boolean, val body: JsonObject) {
        companion object {
            /**
             * A refusal. [retryable] is false for every refusal this bridge can produce on its own: a
             * locked phone, a missing switch or a disconnected service is not something the caller can
             * fix by calling again.
             */
            fun failed(
                code: String,
                message: String,
                receipt: String? = null,
                retryable: Boolean = false
            ): Outcome = Outcome(
                ok = false,
                body = buildJsonObject {
                    put("ok", false)
                    put("error", code)
                    put("message", message)
                    put("retryable", retryable)
                    if (receipt != null) put("receipt", receipt)
                }
            )
        }
    }

    suspend fun observe(arguments: JsonObject): Outcome
    suspend fun act(arguments: JsonObject): Outcome
    suspend fun verify(arguments: JsonObject): Outcome
}
