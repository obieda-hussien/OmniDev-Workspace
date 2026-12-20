package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.AIModel
import com.omnidev.workspace.data.model.AttachmentMediaType
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ModelProvider
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.TOOL_IMAGE_UNSUPPORTED
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolImage
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.registry.ModelRegistry
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The producer-to-provider path, end to end through the pipeline.
 *
 * The chat loop cannot carry these tools at all, so a channel wired there was dead code; this test
 * runs the real pipeline with a tool that returns an image and reads the requests the model got.
 */
class AgentPipelineImageChannelTest {

    private val jpeg = "iVBORw0KGgoAAAANSUhEUg"

    private class ImageTools(private val images: List<ToolImage>) : ToolManager {
        override fun getToolDefinitions(): List<ToolDefinition> = listOf(
            ToolDefinition("read_file", "read_file", listOf(ToolParameter("path", "string", "Path", false)))
        )

        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult =
            ToolExecutionResult("Screen captured", images = images)
    }

    private fun registerVisionModel(id: String) = ModelRegistry.restoreProviderModels(
        ModelProvider.OPENAI,
        listOf(AIModel(id = id, displayName = "vision test", provider = ModelProvider.OPENAI, contextWindow = 128_000, supportsVision = true))
    )

    /** A model the registry knows about that cannot see images. */
    private fun registerTextOnlyModel(id: String) = ModelRegistry.restoreProviderModels(
        ModelProvider.OPENAI,
        listOf(AIModel(id = id, displayName = "text only", provider = ModelProvider.OPENAI, contextWindow = 128_000))
    )

    private fun toolCall(id: String) = ToolCall(id, "read_file", mapOf("path" to "/tmp/screen.png"))

    private fun toolImages(request: CompletionRequest) =
        request.messages.filter { it.role == MessageRole.USER }.flatMap { message ->
            message.attachments.filter { it.mediaType == AttachmentMediaType.IMAGE }
        }

    @Test fun `a tool image reaches the model on a user turn and never as text`() = runTest {
        registerVisionModel("OPENAI::vision-test")
        val requests = mutableListOf<CompletionRequest>()
        val pipeline = AgentPipeline(
            ImageTools(listOf(ToolImage("image/jpeg", jpeg, "screenshot.jpg"))),
            completionProvider = { request ->
                requests += request
                if (requests.size == 1) CompletionResponse("", listOf(toolCall("call-1")))
                else CompletionResponse("It shows the home screen")
            },
            config = AgentConfig(maxIterations = 3, enableRetry = false, enableMemoryTrimming = false)
        )

        pipeline.execute("Look at the screen", modelId = "OPENAI::vision-test", scopePath = "/tmp").toList()

        val afterTool = requests[1]
        val images = toolImages(afterTool)
        assertTrue(images.size == 1)
        assertTrue(images.single().base64Data == jpeg)
        val toolTurn = afterTool.messages.single { it.role == MessageRole.TOOL }
        assertFalse(toolTurn.content.contains(jpeg))
        assertTrue(toolTurn.content.contains("image attached for model inspection"))
        assertTrue(toolTurn.attachments.isEmpty())
    }

    @Test fun `a blind model gets the limit instead of the image`() = runTest {
        registerTextOnlyModel("OPENAI::text-only")
        val requests = mutableListOf<CompletionRequest>()
        val pipeline = AgentPipeline(
            ImageTools(listOf(ToolImage("image/jpeg", jpeg, "screenshot.jpg"))),
            completionProvider = { request ->
                requests += request
                if (requests.size == 1) CompletionResponse("", listOf(toolCall("call-1")))
                else CompletionResponse("I cannot see images")
            },
            config = AgentConfig(maxIterations = 3, enableRetry = false, enableMemoryTrimming = false)
        )

        pipeline.execute("Look at the screen", modelId = "OPENAI::text-only", scopePath = "/tmp").toList()

        val afterTool = requests[1]
        assertTrue(toolImages(afterTool).isEmpty())
        assertTrue(afterTool.messages.single { it.role == MessageRole.TOOL }.content.contains(TOOL_IMAGE_UNSUPPORTED))
    }

    @Test fun `an image from an earlier round is not re-sent`() = runTest {
        registerVisionModel("OPENAI::vision-test")
        val requests = mutableListOf<CompletionRequest>()
        var executions = 0
        val onceOnly = object : ToolManager {
            override fun getToolDefinitions(): List<ToolDefinition> = listOf(
                ToolDefinition("read_file", "read_file", listOf(ToolParameter("path", "string", "Path", false)))
            )

            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                executions++
                // Only the first round captures anything, so any image later would be the old one leaking.
                return if (executions == 1) ToolExecutionResult("Captured", images = listOf(ToolImage("image/jpeg", jpeg, "screenshot.jpg")))
                else ToolExecutionResult("Read without an image")
            }
        }
        val pipeline = AgentPipeline(
            onceOnly,
            completionProvider = { request ->
                requests += request
                when (requests.size) {
                    1 -> CompletionResponse("", listOf(toolCall("call-1")))
                    2 -> CompletionResponse("", listOf(toolCall("call-2")))
                    else -> CompletionResponse("Done")
                }
            },
            config = AgentConfig(maxIterations = 4, enableRetry = false, enableMemoryTrimming = false)
        )

        pipeline.execute("Look at the screen twice", modelId = "OPENAI::vision-test", scopePath = "/tmp").toList()

        // The round that produced the image carries it; the next round does not.
        assertTrue(toolImages(requests[1]).isNotEmpty())
        assertTrue(toolImages(requests[2]).isEmpty())
    }

    @Test fun `a video frame from an earlier round is not re-sent either`() = runTest {
        registerVisionModel("OPENAI::vision-test")
        val requests = mutableListOf<CompletionRequest>()
        val tools = object : ToolManager {
            override fun getToolDefinitions(): List<ToolDefinition> = listOf(
                ToolDefinition("learned_routine", "learned_routine", listOf(ToolParameter("action", "string", "Action", false)))
            )

            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?) =
                ToolExecutionResult("Video sample only.", images = listOf(ToolImage("image/jpeg", jpeg, "video-sample.jpg")))
        }
        val pipeline = AgentPipeline(
            tools,
            completionProvider = { request ->
                requests += request
                when (requests.size) {
                    1 -> CompletionResponse("", listOf(ToolCall("call-1", "learned_routine", mapOf("action" to "video_frame"))))
                    2 -> CompletionResponse("", listOf(toolCall("call-2")))
                    else -> CompletionResponse("Done")
                }
            },
            config = AgentConfig(maxIterations = 4, enableRetry = false, enableMemoryTrimming = false)
        )

        pipeline.execute("Sample the routine video", modelId = "OPENAI::vision-test", scopePath = "/tmp").toList()

        // The frame the extractor stamps as routine-video: must reach the model once and then be dropped.
        assertTrue(toolImages(requests[1]).size == 1)
        assertTrue(toolImages(requests[1]).single().uri.startsWith("routine-video:"))
        assertTrue(toolImages(requests[2]).isEmpty())
    }

    @Test fun `a fresh image replaces the previous one instead of joining it`() = runTest {
        registerVisionModel("OPENAI::vision-test")
        val requests = mutableListOf<CompletionRequest>()
        var call = 0
        val tools = object : ToolManager {
            override fun getToolDefinitions(): List<ToolDefinition> = listOf(
                ToolDefinition("read_file", "read_file", listOf(ToolParameter("path", "string", "Path", false)))
            )

            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
                call++
                return ToolExecutionResult("Captured", images = listOf(ToolImage("image/jpeg", if (call == 1) "FIRST" else "SECOND", "shot-$call.jpg")))
            }
        }
        val pipeline = AgentPipeline(
            tools,
            completionProvider = { request ->
                requests += request
                when (requests.size) {
                    1 -> CompletionResponse("", listOf(toolCall("call-1")))
                    2 -> CompletionResponse("", listOf(toolCall("call-2")))
                    else -> CompletionResponse("Done")
                }
            },
            config = AgentConfig(maxIterations = 4, enableRetry = false, enableMemoryTrimming = false)
        )

        pipeline.execute("Look twice", modelId = "OPENAI::vision-test", scopePath = "/tmp").toList()

        // Two images in the third request would mean the first one leaked alongside the new one.
        val images = toolImages(requests[2])
        assertTrue(images.size == 1)
        assertTrue(images.single().base64Data == "SECOND")
    }

    @Test fun `both evidence schemes are recognised as a tool image`() {
        assertTrue(AgentPipeline.isToolImageUri("tool-image:read_file"))
        assertTrue(AgentPipeline.isToolImageUri("routine-video:sample"))
        assertFalse(AgentPipeline.isToolImageUri("file:///tmp/photo.jpg"))
    }
}
