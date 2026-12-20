package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.AIModel
import com.omnidev.workspace.data.model.ModelProvider
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.model.*
import com.omnidev.workspace.data.tools.*
import com.omnidev.workspace.registry.ModelRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ChatToolLoopTest {
    @org.junit.Before fun installFlavor() = com.omnidev.workspace.core.policy.TierPolicyBootstrap.install()
    private class FakeTools : ToolManager {
        val executed = mutableListOf<String>()
        override fun getToolDefinitions() = (ChatToolLoop.WEB_TOOLS + "semantic_ui").map { ToolDefinition(it, it, listOf(ToolParameter("query", "string", "Query", false))) }
        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
            executed += name
            return ToolExecutionResult("verified result")
        }
    }
    private val request = CompletionRequest("test", listOf(ChatMessage(MessageRole.USER, "Research", messageId = "user")))

    @Test fun `chat exposes only allowed tools and preserves call result pairing`() = runTest {
        val tools = FakeTools()
        var round = 0
        val result = ChatToolLoop(tools).run(request, setOf("web_search_deep"), "user", complete = {
            assertFalse(it.tools.orEmpty().any { tool -> tool.name == "semantic_ui" || tool.name == "web_search_deep" })
            if (round++ == 0) CompletionResponse("", listOf(ToolCall("call-1", "web_search", mapOf("query" to "test"))))
            else {
                assertEquals("call-1", it.messages.last().toolResults.single().toolCallId)
                CompletionResponse("Answer with sources")
            }
        }, event = {})
        assertEquals(listOf("web_search"), tools.executed)
        assertEquals("Answer with sources", result.content)
        assertNull(result.request)
    }

    @Test fun `provider without usage metadata is still accounted without an execution ceiling`() = runTest {
        val usageEvents = mutableListOf<AgentEvent.TokenUsageUpdate>()
        val result = ChatToolLoop(FakeTools()).run(request, emptySet(), "user", complete = {
            CompletionResponse("A useful answer without native usage metadata")
        }, event = { event ->
            if (event is AgentEvent.TokenUsageUpdate) usageEvents += event
        })

        assertEquals("A useful answer without native usage metadata", result.content)
        assertEquals(1, usageEvents.size)
        assertTrue(usageEvents.single().iterationTokens > 0)
        assertTrue(usageEvents.single().totalTokens > 0)
        assertNull(usageEvents.single().budget)
    }

    @Test fun `long saved conversation is compacted before completion without changing stored input`() = runTest {
        val saved = (1..30).flatMap { index -> listOf(
            ChatMessage(MessageRole.USER, "Old question $index " + "x".repeat(3000)),
            ChatMessage(MessageRole.ASSISTANT, "Old answer $index " + "y".repeat(3000))) } +
            ChatMessage(MessageRole.USER, "Current exact instruction")
        val original = request.copy(messages = saved)
        var completions = 0
        val result = ChatToolLoop(null).run(original, emptySet(), "user", complete = {
            completions++
            assertTrue(it.messages.size < saved.size)
            assertEquals("Current exact instruction", it.messages.last().content)
            CompletionResponse("Long conversation answered")
        }, event = {}, toolAccessMode = "DISABLED")
        assertEquals(1, completions)
        assertEquals("Long conversation answered", result.content)
        assertEquals(saved.size, original.messages.size)
    }

    @Test fun `useful research continues beyond the former token round and call ceilings`() = runTest {
        val tools = FakeTools()
        var completions = 0
        val result = ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            assertEquals(request.maxTokens, it.maxTokens)
            if (++completions <= 12) CompletionResponse("", listOf(
                ToolCall("call-$completions", "web_search", mapOf("query" to "page-$completions"))),
                tokensUsed = TokenUsage(64_000, 0, 64_000))
            else CompletionResponse("Verified final research answer")
        }, event = {})
        assertEquals(13, completions)
        assertEquals(12, tools.executed.size)
        assertEquals("Verified final research answer", result.content)
    }

    @Test fun `provider truncation continues in the same response with preserved prefix`() = runTest {
        var completions = 0
        val result = ChatToolLoop(null).run(request, emptySet(), "user", complete = {
            when (++completions) {
                1 -> { assertEquals("", it.responsePrefix); CompletionResponse("First part ", finishReason = "length") }
                2 -> { assertEquals("First part ", it.responsePrefix); assertTrue(it.tools.isNullOrEmpty()); CompletionResponse("second part ", finishReason = "max_tokens") }
                else -> { assertEquals("First part second part ", it.responsePrefix); CompletionResponse("finished", finishReason = "stop") }
            }
        }, event = {}, toolAccessMode = "DISABLED")
        assertEquals(3, completions)
        assertEquals("First part second part finished", result.content)
    }

    @Test fun `repeated provider continuation stops instead of spinning indefinitely`() = runTest {
        var completions = 0
        val result = ChatToolLoop(null).run(request, emptySet(), "user", complete = {
            completions++; CompletionResponse("same unfinished part", finishReason = "length")
        }, event = {}, toolAccessMode = "DISABLED")
        assertEquals(2, completions)
        assertTrue(result.content.contains("provider repeated"))
        assertEquals(1, Regex("same unfinished part").findAll(result.content).count())
    }

    @Test fun `normal final text may repeat a previous chunk without being classified as a loop`() = runTest {
        var completions = 0
        val result = ChatToolLoop(null).run(request, emptySet(), "user", complete = {
            CompletionResponse("repeat ", finishReason = if (++completions == 1) "length" else "stop")
        }, event = {}, toolAccessMode = "DISABLED")
        assertEquals("repeat repeat ", result.content)
    }

    @Test fun `empty provider response returns an explicit diagnostic instead of blank success`() = runTest {
        val result = ChatToolLoop(null).run(request, emptySet(), "user", complete = {
            CompletionResponse("", finishReason = "length")
        }, event = {}, toolAccessMode = "DISABLED")
        assertTrue(result.content.contains("provider returned no answer"))
    }

    @Test fun `user cancellation interrupts automatic output continuation`() = runTest {
        var completions = 0
        try {
            ChatToolLoop(null).run(request, emptySet(), "user", complete = {
                if (++completions == 4) throw CancellationException("user stop")
                CompletionResponse("part $completions", finishReason = "length")
            }, event = {}, toolAccessMode = "DISABLED")
            fail("User cancellation must propagate")
        } catch (_: CancellationException) { assertEquals(4, completions) }
    }

    @Test fun `UI continuation prefix is never serialized to the provider`() {
        val encoded = kotlinx.serialization.json.Json.encodeToString(
            CompletionRequest.serializer(), request.copy(responsePrefix = "UI_ONLY_PREFIX"))
        assertFalse(encoded.contains("UI_ONLY_PREFIX"))
        assertFalse(encoded.contains("responsePrefix"))
    }

    @Test fun `mode tool proposes but never executes a worker`() = runTest {
        org.junit.Assume.assumeTrue(OmniMode.permitted(OmniMode.SWARM))
        val tools = FakeTools()
        val result = ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            CompletionResponse("", listOf(ToolCall("request", ChatToolLoop.REQUEST_MODE,
                mapOf("mode" to "SWARM", "reason" to "Enable independent workers?"))))
        }, event = {})
        assertTrue(tools.executed.isEmpty())
        assertEquals("SWARM", result.request?.mode)
        assertEquals("pending", result.request?.status)
        assertEquals("user", result.request?.originMessageId)
    }

    @Test fun `unknown tools never reach executor and repetition is bounded`() = runTest {
        val tools = FakeTools()
        var completions = 0
        ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            completions++
            CompletionResponse("", listOf(ToolCall("call-$completions", "semantic_ui", emptyMap())))
        }, event = {})
        assertTrue(tools.executed.isEmpty())
        assertEquals(4, completions)
    }

    @Test fun `duplicate web calls execute once`() = runTest {
        val tools = FakeTools()
        ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            CompletionResponse("", listOf(ToolCall("same", "web_search", mapOf("query" to "test"))))
        }, event = {})
        assertEquals(1, tools.executed.size)
    }

    @Test fun `transient read failure can retry exact arguments once`() = runTest {
        var dispatched = 0
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("web_search", "Search", listOf(ToolParameter("query", "string", "Query"))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                dispatched++
                return if (dispatched == 1) ToolExecutionResult("timeout", true, retryable = true)
                else ToolExecutionResult("Verified search result")
            }
        }
        var round = 0
        val result = ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            if (++round <= 2) CompletionResponse("", listOf(ToolCall("read-$round", "web_search", mapOf("query" to "test"))))
            else CompletionResponse("Found")
        }, event = {})
        assertEquals(2, dispatched)
        assertEquals("Found", result.content)
    }
    @Test fun `preflight failure allows a corrected or alternative call next round`() = runTest {
        val tools = FakeTools()
        var round = 0
        val result = ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("invalid", "unavailable", emptyMap())))
                2 -> CompletionResponse("", listOf(ToolCall("valid", "web_search", mapOf("query" to "test"))))
                else -> CompletionResponse("Found")
            }
        }, event = {})
        assertEquals(listOf("web_search"), tools.executed)
        assertEquals("Found", result.content)
    }
    @Test fun `valid mode proposal survives invalid batch member without dispatch`() = runTest {
        org.junit.Assume.assumeTrue(OmniMode.permitted(OmniMode.AGENT))
        val tools = FakeTools()
        val result = ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
            CompletionResponse("", listOf(ToolCall("bad", "missing_tool", emptyMap()), ToolCall("mode", ChatToolLoop.REQUEST_MODE,
                mapOf("mode" to "AGENT", "reason" to "Approve execution?"))))
        }, event = {})
        assertTrue(tools.executed.isEmpty())
        assertEquals("AGENT", result.request?.mode)
    }
    @Test fun `uncertain mutation is never replayed on identical arguments`() = runTest {
        var dispatched = 0
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("media_generation", "Generate", listOf(ToolParameter("prompt", "string", "Prompt"))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                dispatched++
                throw java.io.IOException("connection interrupted")
            }
        }
        var round = 0
        ChatToolLoop(tools).run(request.copy(messages = listOf(ChatMessage(MessageRole.USER, "Draw a tree"))), emptySet(), "user", complete = {
            if (++round <= 3) CompletionResponse("", listOf(ToolCall("write-$round", "media_generation", mapOf("prompt" to "tree"))))
            else CompletionResponse("Generation status uncertain")
        }, event = {})
        assertEquals(1, dispatched)
    }
    @Test fun `cancellation is not converted to tool error`() = runTest {
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("web_search", "search", listOf(ToolParameter("query", "string", "Query", false))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                throw CancellationException("stopped")
            }
        }
        try {
            ChatToolLoop(tools).run(request, emptySet(), "user", complete = {
                CompletionResponse("", listOf(ToolCall("x", "web_search", emptyMap())))
            }, event = {})
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
    }
    @Test fun `chat redacts transient secrets before model history and events`() = runTest {
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("web_search", "search", listOf(ToolParameter("query", "string", "Query", false))))
            override suspend fun executeTool(
                name: String,
                arguments: Map<String, String>,
                scopePath: String?, origin: ToolOrigin?
            ): ToolExecutionResult =
                ToolExecutionResult("otp=819204 result=useful")
        }
        val events = mutableListOf<AgentEvent.ToolResult>()
        var round = 0

        val result = ChatToolLoop(tools).run(
            request,
            emptySet(),
            "user",
            complete = { completion ->
                if (round++ == 0) {
                    CompletionResponse(
                        "",
                        listOf(ToolCall("secret-call", "web_search", mapOf("query" to "test")))
                    )
                } else {
                    val observation = completion.messages.last().toolResults.single().output
                    assertFalse(observation.contains("819204"))
                    assertTrue(observation.contains("[REDACTED]"))
                    CompletionResponse("safe answer")
                }
            },
            event = { event ->
                if (event is AgentEvent.ToolResult) events += event
            }
        )

        assertEquals("safe answer", result.content)
        assertTrue(events.isNotEmpty())
        assertFalse(events.last().output.contains("819204"))
        assertTrue(events.last().output.contains("[REDACTED]"))
    }


    @Test fun `image generation executes in chat and reports queued job without repeating creation`() = runTest {
        var calls = 0
        var rounds = 0
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("media_generation", "Generate media", listOf(ToolParameter("action", "string", "Action"))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                calls++
                return ToolExecutionResult("{\"job_id\":\"local-1\",\"status\":\"queued\"}")
            }
        }
        val mediaRequest = request.copy(messages = listOf(ChatMessage(MessageRole.USER, "Generate an image of a purple sky")))
        val result = ChatToolLoop(tools).run(mediaRequest, emptySet(), "user", complete = {
            assertTrue(it.tools.orEmpty().any { tool -> tool.name == "media_generation" })
            if (rounds++ == 0) CompletionResponse("", listOf(ToolCall("media-1", "media_generation", mapOf("action" to "image"))))
            else CompletionResponse("Your image is generating; the card will update when ready.")
        }, event = {})
        assertEquals(1, calls)
        assertNull(result.request)
        assertTrue(result.content.contains("generating"))
    }
    @Test fun `Arabic and English song requests stay in ordinary chat and expose generation`() = runTest {
        for (text in listOf("اعمل أغنية عن البحر", "اعمل موسيقي هادية", "Generate an instrumental song")) {
            var calls = 0
            val tools = object : ToolManager {
                override fun getToolDefinitions() = listOf(MediaGenerationTool.definition())
                override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                    calls++; assertEquals("music", arguments["action"])
                    return ToolExecutionResult("queued")
                }
            }
            var round = 0
            val result = ChatToolLoop(tools).run(request.copy(messages = listOf(ChatMessage(MessageRole.USER, text))), emptySet(), "user", complete = {
                assertTrue(it.tools.orEmpty().any { it.name == "media_generation" })
                if (round++ == 0) CompletionResponse("", listOf(ToolCall("song", "media_generation", mapOf("action" to "music", "prompt" to text))))
                else CompletionResponse("Generating music")
            }, event = {})
            assertEquals(1, calls); assertNull(result.request)
        }
    }
    @Test fun `disabled media capability is not executed from chat`() = runTest {
        var invoked = false
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("media_generation", "Generate media"))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                invoked = true; return ToolExecutionResult("Unexpected")
            }
        }
        var round = 0
        val mediaRequest = request.copy(messages = listOf(ChatMessage(MessageRole.USER, "Draw a picture of a tree")))
        ChatToolLoop(tools).run(mediaRequest, setOf("media_generation"), "user", complete = {
            assertFalse(it.tools.orEmpty().any { tool -> tool.name == "media_generation" })
            if (round++ == 0) CompletionResponse("", listOf(ToolCall("media-1", "media_generation", emptyMap())))
            else CompletionResponse("Media tool is disabled.")
        }, event = {})
        assertFalse(invoked)
    }

    private class RecoveryTools(
        private val failures: Int,
        private val failTool: String = "brain_reflexion_search",
        private val failure: String = "HTTP 502 Bad Gateway",
    ) : ToolManager {
        val executed = mutableListOf<String>()
        private var attempts = 0
        override fun getToolDefinitions() = ChatToolLoop.CHAT_TOOLS.map {
            ToolDefinition(it, it, listOf(ToolParameter("query", "string", "Query", false)))
        }
        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
            executed += name
            if (name == failTool && attempts < failures) {
                attempts++
                return ToolExecutionResult(failure, true)
            }
            return ToolExecutionResult("Result for $name")
        }
    }

    private fun ask(text: String) = request.copy(messages = listOf(ChatMessage(MessageRole.USER, text)))

    @Test fun `a transient search failure is retried instead of ending the run`() = runTest {
        val tools = RecoveryTools(failures = 1)
        var round = 0
        val result = ChatToolLoop(tools).run(ask("Research Instinct AI"), emptySet(), "user", complete = {
            if (round++ == 0) CompletionResponse("", listOf(ToolCall("c1", "brain_reflexion_search", mapOf("query" to "Instinct AI"))))
            else CompletionResponse("Here is what I found about Instinct AI")
        }, event = {})

        assertEquals(listOf("brain_reflexion_search", "brain_reflexion_search"), tools.executed)
        assertEquals("Here is what I found about Instinct AI", result.content)
        assertNull(result.request)
    }

    @Test fun `a search that keeps failing falls back to web search`() = runTest {
        val tools = RecoveryTools(failures = 99, failTool = "web_search_deep")
        var round = 0
        val result = ChatToolLoop(tools).run(ask("Research Instinct AI"), emptySet(), "user", complete = {
            if (round++ == 0) CompletionResponse("", listOf(ToolCall("c1", "web_search_deep", mapOf("query" to "Instinct AI"))))
            else {
                assertTrue(it.messages.last().toolResults.single().output.contains("web_search"))
                CompletionResponse("Found it: a video about Instinct AI")
            }
        }, event = {})

        assertEquals(listOf("web_search_deep", "web_search_deep", "web_search_deep", "web_search"), tools.executed)
        assertEquals("Found it: a video about Instinct AI", result.content)
    }

    @Test fun `a failing private search never reaches the public web`() = runTest {
        val tools = RecoveryTools(failures = 99, failTool = "search_messages")
        var round = 0
        ChatToolLoop(tools).run(ask("What did we say about the lease"), emptySet(), "user", complete = {
            if (round++ == 0) CompletionResponse("", listOf(ToolCall("c1", "search_messages", mapOf("query" to "the lease"))))
            else CompletionResponse("I could not read the saved messages.")
        }, event = {})

        assertFalse(tools.executed.contains("web_search"))
        assertEquals(listOf("search_messages"), tools.executed.distinct())
    }

    @Test fun `an answer that promises an action with no tool call is replaced`() = runTest {
        val tools = RecoveryTools(failures = 0)
        val result = ChatToolLoop(tools).run(ask("Tell me about Instinct AI"), emptySet(), "user", complete = {
            CompletionResponse("I'll open YouTube on your phone and find the video. It will be ready in a few seconds.")
        }, event = {})

        assertTrue(tools.executed.isEmpty())
        assertEquals(ChatActionClaimGuard.honest(OmniMode.permitted(OmniMode.AGENT)), result.content)
        assertFalse(result.content.contains("ready"))
    }


    @Test fun `a phone request never becomes a promise in prose`() = runTest {
        var called = false
        val result = ChatToolLoop(RecoveryTools(failures = 0)).run(
            ask("find a YouTube video for Instinct AI, open it on my phone, then summarise it"),
            emptySet(), "user", complete = {
                called = true
                CompletionResponse("I'll open YouTube for you")
            }, event = {}
        )

        assertFalse(called)
        assertTrue(result.content == ChatDeviceIntent.reason() || result.content == ChatDeviceIntent.unavailable())
        if (OmniMode.permitted(OmniMode.AGENT)) {
            assertEquals(OmniMode.AGENT.name, result.request?.mode)
            assertEquals(ChatDeviceIntent.reason(), result.content)
        } else {
            assertNull(result.request)
            assertEquals(ChatDeviceIntent.unavailable(), result.content)
        }
    }

    @Test fun `tool call json the model wrote is never delivered as the answer`() = runTest {
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(
                ToolDefinition("read_file", "Read", listOf(ToolParameter("path", "string", "Path", true)))
            )
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult =
                ToolExecutionResult("Error: permission denied", true)
        }
        var round = 0
        val result = ChatToolLoop(tools).run(ask("Read the report"), emptySet(), "user", complete = {
            if (round++ == 0) CompletionResponse("", listOf(ToolCall("c1", "read_file", mapOf("path" to "/sdcard/report.txt"))))
            else CompletionResponse("{\"name\": \"finish_task\", \"arguments\": {\"status\": \"incomplete\"}}")
        }, event = {})

        assertFalse(result.content.contains("finish_task"))
        assertFalse(result.content.contains("{"))
        assertTrue(result.content.startsWith("I couldn't finish that"))
    }

    /** A tool that captures pixels: it answers with an image beside its text, never base64 in the text. */
    private class ImageTools(private val image: ToolImage) : ToolManager {
        override fun getToolDefinitions() = listOf(ToolDefinition("web_search", "web_search", listOf(ToolParameter("query", "string", "Query", false))))
        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult =
            ToolExecutionResult("Screen captured", images = listOf(image))
    }

    private val jpeg = "iVBORw0KGgoAAAANSUhEUg"

    private fun registerVisionModel(id: String) = ModelRegistry.restoreProviderModels(
        ModelProvider.OPENAI,
        listOf(AIModel(id = id, displayName = "vision test", provider = ModelProvider.OPENAI, contextWindow = 128_000, supportsVision = true))
    )

    @Test fun `a tool image reaches the model as an image and never as text`() = runTest {
        registerVisionModel("OPENAI::vision-test")
        var round = 0
        var request: CompletionRequest? = null
        ChatToolLoop(ImageTools(ToolImage("image/jpeg", jpeg, "screenshot.jpg"))).run(
            CompletionRequest("OPENAI::vision-test", listOf(ChatMessage(MessageRole.USER, "look at the screen", messageId = "user"))),
            emptySet(), "user",
            complete = {
                request = it
                if (round++ == 0) CompletionResponse("", listOf(ToolCall("call-1", "web_search", mapOf("query" to "screen"))))
                else CompletionResponse("It shows the home screen")
            },
            event = {}
        )

        val toolMessage = request!!.messages.last { it.role == MessageRole.TOOL }
        assertEquals(1, toolMessage.attachments.size)
        assertEquals(jpeg, toolMessage.attachments.single().base64Data)
        assertEquals(AttachmentMediaType.IMAGE, toolMessage.attachments.single().mediaType)
        assertFalse(toolMessage.content.contains(jpeg))
        assertTrue(toolMessage.content.contains("image attached for model inspection"))
        assertFalse(toolMessage.toolResults.single().output.contains(jpeg))
    }

    @Test fun `a tool image is dropped with an explicit limit when the model cannot see`() = runTest {
        var round = 0
        var request: CompletionRequest? = null
        ChatToolLoop(ImageTools(ToolImage("image/jpeg", jpeg, "screenshot.jpg"))).run(
            CompletionRequest("test", listOf(ChatMessage(MessageRole.USER, "look at the screen", messageId = "user"))),
            emptySet(), "user",
            complete = {
                request = it
                if (round++ == 0) CompletionResponse("", listOf(ToolCall("call-1", "web_search", mapOf("query" to "screen"))))
                else CompletionResponse("I cannot see images")
            },
            event = {}
        )

        val toolMessage = request!!.messages.last { it.role == MessageRole.TOOL }
        assertTrue(toolMessage.attachments.isEmpty())
        assertTrue(toolMessage.content.contains(ChatToolLoop.TOOL_IMAGE_UNSUPPORTED))
        assertFalse(toolMessage.content.contains(jpeg))
    }

}
