package com.omnidev.workspace.data.network

import com.omnidev.workspace.data.model.AIModel
import com.omnidev.workspace.data.model.AttachmentMediaType
import com.omnidev.workspace.data.model.AttachmentMeta
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ModelProvider
import com.omnidev.workspace.data.model.ModelRole
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.routing.AutoModelRouter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tool image has to survive the trip to the provider as an image.
 *
 * The OpenAI-compatible path is the one most configured models take, and its `tool` role is
 * text-only, so the image has to leave in the turn after the tool result. These tests pin that
 * shape and the routing precondition that keeps a blind model from being handed one.
 */
class ToolImagePayloadTest {

    private val base64 = "iVBORw0KGgoAAAANSUhEUg"

    private fun requestWithToolImage() = CompletionRequest(
        modelId = "OPENAI::vision-test",
        messages = listOf(
            ChatMessage(MessageRole.USER, "Look at the screen"),
            ChatMessage(MessageRole.ASSISTANT, "", toolCalls = listOf(ToolCall("c1", "visual_inspector", emptyMap()))),
            ChatMessage(
                MessageRole.TOOL,
                "Screenshot captured. [1 image attached for model inspection]",
                toolResults = listOf(ToolCallResult("c1", "visual_inspector", "Screenshot captured.")),
                attachments = listOf(
                    AttachmentMeta(
                        uri = "tool-image:visual_inspector",
                        mimeType = "image/jpeg",
                        fileName = "screenshot.jpg",
                        sizeBytes = 12,
                        mediaType = AttachmentMediaType.IMAGE,
                        base64Data = base64
                    )
                )
            )
        )
    )

    @Test fun toolImageTravelsAsTheUserTurnAfterTheToolMessages() {
        val messages = CompletionService().openAiMessages(requestWithToolImage())

        assertEquals(listOf("user", "assistant", "tool", "user"), messages.map { it.role })
        val imageTurn = messages.last().content as JsonArray
        assertEquals("image_url", imageTurn[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/jpeg;base64,$base64",
            imageTurn[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        )
        // The turn names its images, so two tools in one round stay distinguishable.
        assertTrue(imageTurn[0].jsonObject["text"]!!.jsonPrimitive.content.contains("screenshot.jpg"))
    }

    @Test fun theToolTurnKeepsOnlyTheMarkerAndNeverTheBytes() {
        val messages = CompletionService().openAiMessages(requestWithToolImage())

        val toolText = messages.single { it.role == "tool" }.content.jsonPrimitive.content
        assertFalse(toolText.contains(base64))
        assertTrue(toolText.contains("image attached for model inspection"))
    }

    @Test fun autoRoutingOnlyOffersModelsThatCanSeeTheImage() {
        val seeing = AIModel(id = "OPENAI::vision-test", displayName = "vision", provider = ModelProvider.OPENAI,
            contextWindow = 128_000, supportsVision = true)
        val blind = AIModel(id = "OPENAI::text-only", displayName = "text", provider = ModelProvider.OPENAI,
            contextWindow = 128_000)

        val candidates = AutoModelRouter.candidates(
            models = listOf(seeing, blind),
            connected = setOf(ModelProvider.OPENAI),
            role = ModelRole.CHAT,
            selection = AutoModelRouter.FREE_FIRST_WITH_PAID,
            localReady = false,
            requiresVision = true,
            requiresTools = false
        )

        assertTrue(candidates.isNotEmpty())
        assertTrue(candidates.all { it.supportsVision })
    }

    @Test fun anthropicPutsTheToolResultBeforeTheImage() {
        val messages = CompletionService().anthropicMessages(requestWithToolImage())

        val turn = messages.last()
        val blocks = turn.content as JsonArray
        assertEquals("user", turn.role)
        // Anthropic rejects a turn whose tool_result does not lead it.
        assertEquals("tool_result", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        val imageIndex = blocks.indexOfFirst { it.jsonObject["type"]!!.jsonPrimitive.content == "image" }
        assertTrue(imageIndex > 0)
        assertEquals(base64, blocks[imageIndex].jsonObject["source"]!!.jsonObject["data"]!!.jsonPrimitive.content)
    }
}
