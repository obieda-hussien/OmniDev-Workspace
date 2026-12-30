package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.data.network.OmniDevVpnService
import com.omnidev.workspace.data.network.DnsMonitorPacket
import android.net.VpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * VPNControlTool — Provides the agent with full control over the local VPN tunnel,
 * allowing it to start/stop the monitor, manage blocklists, and analyze live traffic.
 */
object VPNControlTool {

    suspend fun execute(context: Context, action: String, arguments: Map<String, String>): ToolExecutionResult = withContext(Dispatchers.IO) {
        when (action.lowercase()) {
            "start" -> {
                if (OmniDevVpnService.isRunning) return@withContext ToolExecutionResult("VPN is already running.")
                if (VpnService.prepare(context) != null) return@withContext ToolExecutionResult("VPN consent required.", isError = true)
                OmniDevVpnService.startVpn(context)
                ToolExecutionResult("✅ VPN start command issued. Check 'status' in a moment.")
            }
            "stop" -> {
                if (!OmniDevVpnService.isRunning) return@withContext ToolExecutionResult("VPN is not running.")
                OmniDevVpnService.stopVpn(context)
                ToolExecutionResult("✅ VPN stop command issued.")
            }
            "status" -> {
                val status = JSONObject().apply {
                    put("isRunning", OmniDevVpnService.isRunning)
                    put("mode", OmniDevVpnService.MODE)
                    put("lastError", OmniDevVpnService.lastError ?: JSONObject.NULL)
                    put("totalBytesIn", OmniDevVpnService.totalBytesIn.get())
                    put("totalBytesOut", OmniDevVpnService.totalBytesOut.get())
                    put("blockedCount", OmniDevVpnService.blockedDomains.size)
                    put("logSize", OmniDevVpnService.trafficLog.size)
                }
                ToolExecutionResult(status.toString(2))
            }
            "get_logs" -> {
                val limit = (arguments["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
                val logs = synchronized(OmniDevVpnService.trafficLog) { OmniDevVpnService.trafficLog.takeLast(limit) }
                val array = JSONArray()
                logs.forEach { entry ->
                    array.put(JSONObject().apply {
                        put("time", entry.timestamp)
                        put("type", entry.type)
                        put("host", entry.host)
                        put("bytes", entry.bytes)
                    })
                }
                ToolExecutionResult(array.toString(2))
            }
            "block_domain" -> {
                val domain = arguments["domain"]?.let(DnsMonitorPacket::normalizeDomain) ?: return@withContext ToolExecutionResult("Expected a DNS domain, not an IP.", isError = true)
                OmniDevVpnService.addBlockedDomain(domain)
                ToolExecutionResult("✅ Domain '$domain' added to blocklist.")
            }
            "unblock_domain" -> {
                val domain = arguments["domain"]?.let(DnsMonitorPacket::normalizeDomain) ?: return@withContext ToolExecutionResult("Expected a DNS domain, not an IP.", isError = true)
                OmniDevVpnService.removeBlockedDomain(domain)
                ToolExecutionResult("✅ Domain '$domain' removed from blocklist.")
            }
            "clear_logs" -> {
                OmniDevVpnService.clearLog()
                ToolExecutionResult("✅ VPN logs and stats cleared.")
            }
            else -> ToolExecutionResult("Unknown VPN action '$action'.", isError = true)
        }
    }

    fun getToolDefinitions(): List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "vpn_control",
            description = "Control the local DNS-only IPv4 UDP monitor and domain blocklist. No full traffic, IPv6, Private DNS or DoH inspection. Actions: 'start', 'stop', 'status', 'get_logs', 'block_domain', 'unblock_domain', 'clear_logs'.",
            parameters = listOf(
                ToolParameter("action", "string", "The action to perform.", required = true,
                    // The dispatch above is this list; it lowercases the action before matching.
                    allowedValues = listOf(
                        "start", "stop", "status", "get_logs", "block_domain", "unblock_domain", "clear_logs"
                    )),
                ToolParameter("domain", "string", "Domain to block/unblock (required for block/unblock actions).", required = false,
                    requiredForActions = listOf("block_domain", "unblock_domain")),
                ToolParameter("limit", "string", "Max log entries to return (default 50).", required = false)
            )
        )
    )
}
