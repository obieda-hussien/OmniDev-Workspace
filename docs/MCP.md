# MCP on OmniDev

MCP runs in two directions here, and they are separate features that share the protocol and nothing
else:

- **The app is an MCP client.** It connects to external MCP servers over HTTP, discovers their tools,
  and exposes them to the agent loop beside the 165 built-in ones.
- **The phone is an MCP server.** A computer can attach over `adb` and read this phone's screen, and
  act on it only if you allow that.

## External MCP servers

The client lives in `app/src/main/java/com/omnidev/workspace/data/mcp/`: `McpConfigManager` keeps the
server list in encrypted preferences, `McpHttpClient` speaks the transport (with `CancellableMcpHttp`
and `StreamableMcpConnection` for the streaming case), `McpToolDiscovery` and `McpRegistry` turn what a
server advertises into Omni tool definitions, and `RemoteMcpConnection`/`McpConnection` hold the live
session.

A discovered tool is named `mcp_<server>_<tool>`, which is how a call is routed back to the server that
offered it. The tool list is per server and can be narrowed with the `tools` entry in its configuration;
`*` means every tool that server advertises.

A fresh installation starts with 5 HTTP servers configured and no credentials: context7, usefulai, microsoft-learn, github, mt-manager. [Default MCP services](MCP_DEFAULT_SERVICES.md) lists them exactly as they are
written, and the settings screen is where they are edited, enabled or removed.

## Computer bridge (device MCP)

An agent on a computer can read this phone's screen and, only if the user allows it, act on it. The
bridge speaks MCP over a device-side socket that only `adb` can reach. There is no listening TCP port
on the phone, nothing on Wi-Fi, and no relay.

### Enabling it

Settings → Integrations → Computer bridge (MCP).

- **Open the bridge** starts a foreground service with a notification. The socket exists only while
  this is on. The notification names the computer that is connected and carries a Stop action.
- **Allow actions from a computer** is a second, separate switch, off by default. With it off a
  computer can read the screen and check goals but cannot touch the device.
- **Token** is shown once per rotation. **Rotate token** is one tap: it invalidates the old token,
  stops the running bridge and renames the socket, so an old bridge cannot reconnect.

### Connecting from the computer

```sh
adb forward tcp:127.0.0.1:8765 localabstract:<socket name shown in Settings>
OMNI_MCP_TOKEN=<token> python3 scripts/omni-mcp-bridge.py --socket <socket name>
```

The script is standard library only, one file, no pip and no virtualenv. It prints the commands it is
about to run, the socket and the port before running them, and never prints the token.

Point the MCP client at the script as a stdio server. The client sees three tools.

### The three tools

#### `device_observe`

`{"full": false}` returns the active package and activity, a summary, and the interactive nodes with
the ids that `device_act` takes. `{"full": true}` returns the whole parsed tree.

#### `device_act`

One action, and the goal it must reach:

```json
{"action": "click", "node_id": "N3", "postcondition": {"appears": "Wi-Fi"}}
```

Actions: `click`, `long_click`, `type`, `force_click`, `tap_xy`, `swipe`, `scroll`, `back`, `home`,
`recents`. `click`, `force_click` and `tap_xy` require a postcondition; the phone refuses the call
without one and refuses a goal that already holds before the action, because such a goal could not
prove anything.

A result carries the comparison, not a bare ok:

```json
{
  "ok": true,
  "action": "click",
  "receipt": "action=click node_id=N3 expect=appears:Wi-Fi",
  "goal": {"held": true, "expected": "'Wi-Fi' on screen", "observed": "'Wi-Fi' appeared", "elapsed_ms": 620},
  "verification": "postcondition held: appears:Wi-Fi after 620ms",
  "output": "✅ clicked [N3]; goal confirmed: 'Wi-Fi' appeared after 620ms"
}
```

A miss is `isError: true` with `classification: "POSTCONDITION_FAILED"`, the same `goal` object and a
message telling the caller to read the screen before repeating the action. There is no automatic retry.

#### `device_verify`

`{"postcondition": {"disappears": "Loading"}}` checks a goal against the current screen without acting,
with the same evaluator and the same verdict shape.

### What can go wrong, and what it looks like

- `ACCESSIBILITY_OFF`: the Omni accessibility service is not connected, so there is no screen.
- `ACTIONS_DISABLED`: the computer asked to act while the action switch is off.
- `POSTCONDITION_REQUIRED`, `INVALID_POSTCONDITION`, `UNKNOWN_ACTION`, `MISSING_NODE_ID`,
  `MISSING_TEXT`, `MISSING_COORDINATES`: the call was refused before anything ran.
- `DEVICE_LOCKED`, `SCREEN_OFF`: the phone is locked or its screen is off. `device_observe` and
  `device_act` refuse before touching anything, with `retryable: false` and a receipt saying nothing was
  attempted, so a refusal is never read as a click that missed. `device_verify` still answers from the
  current screen, because it cannot act and an agent may want to poll until the phone is unlocked.

### Security

- The socket is an abstract Unix socket, not a port. Reaching it needs `adb` on the computer, which
  already means the user authorised that computer's key on the phone.
- Every connection must present the token before any MCP message; a wrong token closes the connection.
- The socket name carries a suffix derived from the token, so it is not guessable and it rotates with
  the token.
- One connection at a time, and the service only runs while the toggle is on.
- Every call is written to the audit log and to the Settings list with the tool, the action, the
  verdict and the receipt. Screen content is never logged.

### Limits of this version

- It needs `adb`, so it is a developer bridge rather than an always-on server. Wireless debugging
  works, and the bridge must be reconnected after a reboot or a disconnect.
- There is no `chain` action: one call carries one goal.
- `device_act` is remote mutation. It stays behind its own switch, and irreversible actions still ask
  the user on the phone.

## Implementation plan (historical)

This is the plan that produced the client above, kept for provenance. It was written before the code
existed, so it describes intentions rather than the current implementation: read the source, and
[MCP default services](MCP_DEFAULT_SERVICES.md), for what ships today.

> Planning document. Check the current `data/mcp/` implementation and [README.md](../README.md) before treating proposed capabilities as shipped.

1. **Create MCP Configuration Schema and Manager:**
   - Check if `app/src/main/java/com/omnidev/workspace/domain/mcp` and `app/src/main/java/com/omnidev/workspace/data/mcp` directories exist, create them if not.
   - Create `app/src/main/java/com/omnidev/workspace/domain/mcp/McpConfig.kt` to hold data classes: `McpServerConfig` (type, url, tools, env) and `McpConfig` (map of server names to configs).
   - Create `app/src/main/java/com/omnidev/workspace/data/mcp/McpConfigManager.kt` to handle CRUD operations (`addServer`, `removeServer`, `updateServer`, `getServers`).
   - `McpConfigManager` should use `EncryptedSharedPreferences` for secure storage and expose a `StateFlow<McpConfig>` for reactivity.

2. **Implement MCP HTTP Transport Layer:**
   - Ensure `okhttp-sse` is available in `app/build.gradle.kts`. If not, add the dependency.
   - Create `app/src/main/java/com/omnidev/workspace/data/mcp/McpHttpClient.kt`.
   - Implement the `initialize` method to connect to the SSE endpoint and receive the client ID/session.
   - Implement `tools/list` to fetch remote tools via POST request.
   - Implement `tools/call` to execute a tool.
   - Ensure the HTTP client dynamically attaches headers from `McpServerConfig.env` (e.g. `Authorization: Bearer <key>`) for every request.

3. **Implement MCP Registry for Agent Integration:**
   - Create `app/src/main/java/com/omnidev/workspace/domain/mcp/McpRegistry.kt`.
   - Implement `fetchAllAvailableTools()` which iterates over configured servers from `McpConfigManager`, calls `McpHttpClient.fetchTools()`, and translates the JSON schema to Omni's `ToolDefinition` schema.
   - Translation logic must handle types (string, integer, boolean), nested objects, and `required` arrays flawlessly.
   - Prefix tool names with `mcp_[server_name]_` during translation.

4. **Update AgentPipeline.kt for Dynamic Tool Registration and Routing:**
   - Inject `McpRegistry` and `McpHttpClient` into `AgentPipeline.kt`.
   - Before executing the LLM completion request in `execute()`, fetch dynamic tools via `McpRegistry.fetchAllAvailableTools()` and append them to `toolDefs`.
   - Add the `[DYNAMIC MCP TOOLS AWARENESS]` block to the agent's base system prompt.
   - Intercept tool calls starting with `mcp_` inside the ReAct loop's tool execution phase. Route them to `McpHttpClient.executeTool()`.
   - Wrap the MCP execution in a `try/catch` to gracefully return errors like `"MCP Tool Error: Connection timeout"` instead of crashing the pipeline.

5. **Verify and Test:**
   - Run `./gradlew test` to ensure no regressions.
   - Check compilation by running `./gradlew assembleDebug`.

6. **Complete pre-commit steps:**
   - Complete pre-commit steps to ensure proper testing, verification, review, and reflection are done.
