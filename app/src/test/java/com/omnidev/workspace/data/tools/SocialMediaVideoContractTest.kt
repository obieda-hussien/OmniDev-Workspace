package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.domain.engine.ToolCallPreflight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The video tool's schema has to describe each action's own parameters.
 *
 * The task that exposed this was "open YouTube and search for the new Avengers film". The run called
 * `social_media_video` with play and TikTok opened. The action the task needed, search_youtube, was
 * written in the tool's description, but its own parameter was advertised as optional while play's
 * platform parameter was advertised as required for every call. So the only call shape the schema
 * asked for was a play call, and a search that omitted platform was refused before dispatch.
 */
class SocialMediaVideoContractTest {
    private val guard = ToolCallPreflight(SocialMediaTool.getToolDefinitions())

    private fun call(arguments: Map<String, String>) =
        ToolCall("video-call", "social_media_video", arguments)

    @Test
    fun `a youtube search asks for its query and nothing that belongs to another action`() {
        assertNull(guard.check(call(mapOf("action" to "search_youtube", "query" to "new Avengers film"))))

        val missingQuery = guard.check(call(mapOf("action" to "search_youtube")))
            ?: error("A search with no query passed the contract")
        assertEquals("INVALID_TOOL_ARGUMENTS", missingQuery.classification)
        assertTrue(missingQuery.output, missingQuery.output.contains("query"))
    }

    @Test
    fun `play asks for its own two parameters and no other action asks for them`() {
        assertNull(guard.check(call(mapOf("action" to "play", "url" to URL, "platform" to "youtube"))))

        val noPlatform = guard.check(call(mapOf("action" to "play", "url" to URL)))
            ?: error("play with no platform passed the contract")
        assertTrue(noPlatform.output, noPlatform.output.contains("platform"))

        val noUrl = guard.check(call(mapOf("action" to "play", "platform" to "youtube")))
            ?: error("play with no URL passed the contract")
        assertTrue(noUrl.output, noUrl.output.contains("url"))
    }

    @Test
    fun `every action is callable with exactly the parameters its description names`() {
        val own = mapOf(
            "get_info" to mapOf("url" to URL),
            "get_captions" to mapOf("url" to URL),
            "download" to mapOf("url" to URL),
            "summarize" to mapOf("url" to URL),
            "search_youtube" to mapOf("query" to "new Avengers film"),
            "setup" to emptyMap()
        )
        for ((action, parameters) in own) {
            val failure = guard.check(call(mapOf("action" to action) + parameters))
            assertNull("$action was refused for a parameter it does not take: ${failure?.output}", failure)
        }
    }

    @Test
    fun `an action this tool does not dispatch is named instead of run`() {
        val invented = guard.check(call(mapOf("action" to "watch", "query" to "new Avengers film")))
            ?: error("An unknown action passed the contract")
        assertEquals("INVALID_TOOL_ARGUMENTS", invented.classification)
        assertTrue(invented.output, invented.output.contains("search_youtube"))
    }

    private companion object {
        const val URL = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    }
}
