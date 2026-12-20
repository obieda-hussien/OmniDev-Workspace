package com.omnidev.workspace.ui.chat

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.domain.engine.ChatToolLoop
import com.omnidev.workspace.domain.engine.OmniMode
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class QueuedRunAnswerTest {
    @Before fun installFlavor() = com.omnidev.workspace.core.policy.TierPolicyBootstrap.install()

    @Test fun `queued completion persists sourced Hebrew and CJK fragments intact`() = runTest {
        val requestText = "اقتبس من طلبي: שלום"
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(
                ToolDefinition("read_file", "Read file", listOf(ToolParameter("path", "string", "Path")))
            )
            override suspend fun executeTool(
                name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
            ): ToolExecutionResult = ToolExecutionResult("文件内容")
        }
        var round = 0
        val result = ChatToolLoop(tools).run(
            CompletionRequest("test", listOf(ChatMessage(MessageRole.USER, requestText))),
            emptySet(), "user",
            complete = {
                if (round++ == 0) CompletionResponse(
                    "", listOf(ToolCall("read-1", "read_file", mapOf("path" to "report.txt")))
                ) else CompletionResponse(
                    "The request says שלום. The tool output says 文件内容. " +
                        """{"name":"finish_task","arguments":{"status":"done"}}"""
                )
            },
            event = {}
        )

        val template = ChatMessage(MessageRole.ASSISTANT, "pending")
        var persisted: ChatMessage? = null
        val saved = persistQueuedRunAnswer(result, template) { persisted = it }

        assertEquals(saved, persisted)
        assertNotNull(persisted)
        assertTrue(persisted!!.content.contains("שלום"))
        assertTrue(persisted!!.content.contains("文件内容"))
        assertFalse(persisted!!.content.contains("finish_task"))
    }
}
