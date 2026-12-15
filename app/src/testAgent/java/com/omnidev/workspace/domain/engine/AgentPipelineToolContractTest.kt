package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.model.*
import com.omnidev.workspace.data.tools.*
import com.omnidev.workspace.registry.ModelRegistry
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AgentPipelineToolContractTest {
    private class FakeTools : ToolManager {
        val executed = mutableListOf<String>()
        override fun getToolDefinitions() = listOf(ToolDefinition("read_file", "Read a file", listOf(ToolParameter("path", "string", "Path"))))
        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
            executed += name
            return ToolExecutionResult("verified file content")
        }
    }
    private val config = AgentConfig(maxIterations = 6, enableRetry = false, enableMemoryTrimming = false)

    @Test fun `GitHub enumeration cannot turn a failed project read into verified success`() = runTest {
        var round = 0
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("github_manager", "GitHub repository reads", listOf(
                ToolParameter("action", "string", "Action"), ToolParameter("repo", "string", "Repository", required = false))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?) =
                if (arguments["action"] == "get_repo") ToolExecutionResult("HTTP404", true, classification = "GITHUB_RESOURCE_NOT_FOUND")
                else ToolExecutionResult("Repository names only")
        }
        val pipeline = AgentPipeline(tools, completionProvider = {
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("read", "github_manager", mapOf("action" to "get_repo", "repo" to "a/b"))))
                2 -> CompletionResponse("", listOf(ToolCall("list", "github_manager", mapOf("action" to "list_repos"))))
                else -> CompletionResponse("I reviewed the project source")
            }
        }, config = config)
        val events = pipeline.execute("Review GitHub project source", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
        // The user reads one sentence about the failed read; the tool payload stays in the log.
        val errors = events.filterIsInstance<AgentEvent.Error>().map { it.message }
        // list_repos succeeded before the read failed, so the summary must say that work is kept
        // rather than claim nothing was changed.
        assertTrue(errors.toString(), errors.any { it.contains("What already finished is kept") })
        assertTrue(errors.toString(), errors.none { it.contains("HTTP404") || it.contains("class=") })
    }

    @Test fun `failed GitHub read can recover through a successful exact resource retry`() = runTest {
        var round = 0
        var dispatched = 0
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("github_manager", "GitHub repository reads", listOf(
                ToolParameter("action", "string", "Action"), ToolParameter("repo", "string", "Repository", required = false))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                dispatched++
                return if (dispatched == 1) ToolExecutionResult("HTTP404", true, classification = "GITHUB_RESOURCE_NOT_FOUND")
                else ToolExecutionResult("Verified repository metadata")
            }
        }
        val pipeline = AgentPipeline(tools, completionProvider = {
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("read", "github_manager", mapOf("action" to "get_repo", "repo" to "a/b"))))
                2 -> CompletionResponse("", listOf(ToolCall("retry", "github_manager", mapOf("action" to "get_repo", "repo" to "a/b"))))
                else -> CompletionResponse("Repository metadata inspected")
            }
        }, config = config)
        val events = pipeline.execute("Inspect GitHub repository metadata", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(2, dispatched)
        assertEquals("Repository metadata inspected", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
    }

    @Test fun `invented tool triggers runtime recovery without a discover call`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> {
                    assertFalse(request.systemPrompt.orEmpty().contains(TextToolCallAdapter.CONTRACT))
                    CompletionResponse("", listOf(ToolCall("bad", "imaginary", emptyMap())))
                }
                2 -> {
                    assertTrue(request.messages.last().content.contains("automatically retrieved"))
                    CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "a.kt"))))
                }
                else -> CompletionResponse("Verified")
            }
        }, config = config)
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(listOf("read_file"), tools.executed)
        assertTrue(events.any { it is AgentEvent.FinalAnswer })
    }

    @Test fun `operation routing cannot bypass worker scope`() = runTest {
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = {
            CompletionResponse("""{"omni_operation":{"intent":"read_file","arguments":{"path":"a.kt"}}}""")
        }, toolCallEligibility = { "READ_ONLY_WORKER: not allowed" }, config = config)
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(tools.executed.isEmpty())
        assertTrue(events.filterIsInstance<AgentEvent.Error>().any { it.message.startsWith("READ_ONLY_WORKER:") })
    }

    @Test fun `model without discovery can recover from unavailable tool reply`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> CompletionResponse("I cannot find a tool for this")
                2 -> {
                    assertTrue(request.messages.last().content.contains("automatically retrieved"))
                    CompletionResponse("""{"omni_operation":{"intent":"read_file","arguments":{"path":"a.kt"}}}""")
                }
                else -> CompletionResponse("Verified")
            }
        }, config = config)
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(listOf("read_file"), tools.executed)
        assertTrue(events.any { it is AgentEvent.FinalAnswer })
    }

    @Test fun `operation proposal still requires argument preflight`() = runTest {
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = {
            CompletionResponse("""{"omni_operation":{"intent":"read_file","arguments":{"wrong":"a.kt"}}}""")
        }, config = config)
        pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(tools.executed.isEmpty())
    }

    @Test fun `unavailable tool replies are bounded and not published as success`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = {
            round++
            CompletionResponse("مفيش أداة مناسبة")
        }, config = config)
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(3, round)
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
        assertTrue(tools.executed.isEmpty())
    }

    @Test fun `weak model corrects invented tool using discovery before execution`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("bad", "fake_read", emptyMap())))
                2 -> {
                    assertTrue(request.messages.last().content.contains("TOOL_NOT_EXPOSED"))
                    CompletionResponse("", listOf(ToolCall("discover", "discover_tools", mapOf("query" to "read_file"))))
                }
                3 -> CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "a.kt"))))
                else -> CompletionResponse("Verified")
            }
        }, config = config)
        val events = pipeline.execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(listOf("read_file"), tools.executed)
        assertEquals("Verified", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
    }
    @Test fun `invalid batches get guided recoveries with the exact tool list before the run stops`() = runTest {
        val tools = FakeTools()
        var calls = 0
        var sawExactToolList = false
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            if (request.messages.last().content.contains("read_file(path*)")) sawExactToolList = true
            CompletionResponse("", listOf(ToolCall("bad-${++calls}", "imaginary", emptyMap())))
        }, config = AgentConfig(maxIterations = 12, enableRetry = false, enableMemoryTrimming = false))
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(tools.executed.isEmpty())
        // 3 invalid batches, then two guided recoveries of 3 more each before giving up.
        assertEquals(9, calls)
        assertTrue(sawExactToolList)
        assertTrue(events.filterIsInstance<AgentEvent.Error>().any { it.message.contains("three corrections") })
    }
    @Test fun `unsupported success claim after failed batch is not published as completion`() = runTest {
        var round = 0
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = {
            if (++round == 1) CompletionResponse("", listOf(ToolCall("bad", "read_file", emptyMap())))
            else CompletionResponse("I verified the file successfully")
        }, config = config)
        val events = pipeline.execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(tools.executed.isEmpty())
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
        // The claim is still refused; what the user reads is one sentence, not a runtime report.
        val errors = events.filterIsInstance<AgentEvent.Error>().map { it.message }
        assertTrue(errors.toString(), errors.any { it.contains("Nothing was opened or changed") })
        assertTrue(errors.toString(), errors.none { it.contains("unverified") })
    }
    @Test fun `disabled tools cannot be restored with preferred names or discovery`() = runTest {
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = {
            assertTrue(it.tools.orEmpty().isEmpty())
            CompletionResponse("", listOf(ToolCall("bad", "read_file", mapOf("path" to "a"))))
        }, config = config.copy(maxIterations = 1))
        pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp",
            disabledToolNames = setOf("read_file"), preferredToolNames = setOf("read_file")).toList()
        assertTrue(tools.executed.isEmpty())
    }
    @Test fun `nonfunction model executes through text protocol without native payloads`() = runTest {
        val id = "contract-text-model"
        val originalModels = ModelRegistry.modelsByProvider[ModelProvider.OPENAI].orEmpty()
        ModelRegistry.setProviderModels(ModelProvider.OPENAI, originalModels + AIModel(id, "Contract text model", ModelProvider.OPENAI,
            contextWindow = 64_000, supportsFunctionCalling = false))
        val tools = FakeTools()
        var round = 0
        try {
            val pipeline = AgentPipeline(tools, completionProvider = { request ->
                assertNull(request.tools)
                assertTrue(request.systemPrompt.orEmpty().contains(TextToolCallAdapter.CONTRACT))
                assertTrue(request.systemPrompt.orEmpty().contains("CURRENT LOADED TOOLS"))
                assertTrue(request.messages.all { it.toolCalls.isEmpty() && it.toolResults.isEmpty() && it.role != MessageRole.TOOL })
                if (++round == 1) CompletionResponse("""{"omni_tool_call":{"name":"read_file","arguments":{"path":"a.kt"}}}""")
                else {
                    assertTrue(request.messages.last().content.contains("verified file content"))
                    CompletionResponse("Verified")
                }
            }, config = config)
            pipeline.execute("Read file", modelId = id, scopePath = "/tmp").toList()
            assertEquals(listOf("read_file"), tools.executed)
        } finally { ModelRegistry.setProviderModels(ModelProvider.OPENAI, originalModels) }
    }

    private fun launcherTools(executed: MutableList<String>) = object : ToolManager {
        override fun getToolDefinitions() = listOf(ToolDefinition("omni_link", "Launcher control", listOf(
            ToolParameter("action", "string", "Action"), ToolParameter("action_name", "string", "Capability"),
            ToolParameter("json_payload", "string", "Payload", required = false))))
        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
            val action = arguments.getValue("action_name")
            val alreadyMoved = "launcher.move_items" in executed
            executed += action
            val data = if (action == "launcher.move_items") "{\"reloadScheduled\":true}"
            else "{\"revision\":\"${if (alreadyMoved) "new" else "old"}\"}"
            return ToolExecutionResult(org.json.JSONObject().put("ok", true).put("result_json",
                org.json.JSONObject().put("type", "com.omnilink.sdk.ActionOutcome.Success").put("data", org.json.JSONObject(data)).toString()).toString())
        }
    }
    @Test fun `launcher read only run cannot publish or learn success`() = runTest {
        var round = 0
        val executed = mutableListOf<String>()
        val pipeline = AgentPipeline(launcherTools(executed), completionProvider = {
            if (++round == 1) CompletionResponse("", listOf(ToolCall("health", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.health"))))
            else CompletionResponse("Home arranged successfully")
        }, config = config)
        val events = pipeline.execute("Organize launcher home screen", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
        assertTrue(events.filterIsInstance<AgentEvent.Error>().any { it.message.contains("unverified") })
        assertEquals(listOf("launcher.health"), executed)
    }
    @Test fun `launcher scheduled mutation is verified before completion`() = runTest {
        var round = 0
        val executed = mutableListOf<String>()
        val pipeline = AgentPipeline(launcherTools(executed), completionProvider = {
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("read", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout"))))
                2 -> CompletionResponse("", listOf(ToolCall("move", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.move_items", "json_payload" to "{\"expectedRevision\":\"old\"}"))))
                3 -> CompletionResponse("Arranged")
                4 -> CompletionResponse("", listOf(ToolCall("verify", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout"))))
                else -> CompletionResponse("Verified arrangement")
            }
        }, config = config)
        val events = pipeline.execute("Organize launcher home screen", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(listOf("launcher.get_layout", "launcher.move_items", "launcher.get_layout"), executed)
        assertEquals(1, events.filterIsInstance<AgentEvent.FinalAnswer>().size)
    }

    @Test fun `launcher steering verifies acknowledged changes without repeating mutation`() = runTest {
        var round = 0
        val executed = mutableListOf<String>()
        val control = RunSteering()
        val delegate = launcherTools(executed)
        val tools = object : ToolManager by delegate {
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                val result = delegate.executeTool(name, arguments, scopePath)
                if (arguments["action_name"] == "launcher.move_items") control.submit("Keep the dock unchanged")
                return result
            }
        }
        val pipeline = AgentPipeline(tools, completionProvider = {
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("read", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout"))))
                2 -> CompletionResponse("", listOf(ToolCall("move", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.move_items", "json_payload" to "{\"expectedRevision\":\"old\"}"))))
                3 -> CompletionResponse("", listOf(ToolCall("verify", "omni_link", mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout"))))
                else -> CompletionResponse("Verified arrangement with dock preserved")
            }
        }, config = config)
        val events = pipeline.execute("Organize launcher home screen", modelId = "gpt-4o-mini", scopePath = "/tmp", steering = control).toList()
        assertEquals(listOf("launcher.get_layout", "launcher.move_items", "launcher.get_layout"), executed)
        assertEquals(1, events.filterIsInstance<AgentEvent.FinalAnswer>().size)
    }
}
