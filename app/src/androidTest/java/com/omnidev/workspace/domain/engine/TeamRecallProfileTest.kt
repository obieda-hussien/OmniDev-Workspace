package com.omnidev.workspace.domain.engine

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omnidev.workspace.BuildConfig
import com.omnidev.workspace.OmniDevApp
import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.db.entities.ChatMessageEntity
import com.omnidev.workspace.data.db.entities.ChatSessionEntity
import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.repository.SettingsRepository
import com.omnidev.workspace.data.tools.MemoryManager
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolManager
import java.util.UUID
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TeamRecallProfileTest {
    @Test fun teamSynthesisHonorsSavedMemoryAndHistoryIndependently() = runBlocking {
        assumeTrue(BuildConfig.ALLOW_TEAM)
        val context = OmniDevApp.instance.applicationContext
        val settings = SettingsRepository(context)
        val previousName = settings.observeUserName().first().orEmpty()
        val previousPersona = settings.observeUserPersona().first().orEmpty()
        val previousProfile = settings.observeProfilePersonalization().first()
        val chats = OmniDevDatabase.getInstance(context)
        val database = Room.inMemoryDatabaseBuilder(context, OmniDevDatabase::class.java).build()
        val topic = "recallfixture" + UUID.randomUUID().toString().replace("-", "")
        val memoryText = "Saved memory fixture"
        val historyText = "We talked about $topic, so explain the older conversation about $topic."
        try {
            val session = chats.chatSessionDao().insert(ChatSessionEntity(title = topic))
            try {
                chats.chatMessageDao().insert(
                    ChatMessageEntity(sessionId = session, role = "USER", content = historyText)
                )
                val knowledge = database.knowledgeDao()
                knowledge.insert(KnowledgeSnippet(category = "user_preference", content = memoryText, tags = "fixture"))
                val tools = object : ToolManager {
                    override fun getToolDefinitions() = emptyList<ToolDefinition>()
                    override suspend fun executeTool(
                        name: String,
                        arguments: Map<String, String>,
                        scopePath: String?,
                        origin: com.omnidev.workspace.data.tools.ToolOrigin?
                    ) = error("This run uses tool-free workers")
                }
                val synthesisPrompts = mutableListOf<String>()
                val team = SwarmOrchestrator(
                    toolManager = tools,
                    memoryManager = MemoryManager(knowledge),
                    completionProvider = { request ->
                        val prompt = request.systemPrompt.orEmpty()
                        when {
                            "Omni Team Orchestrator" in prompt -> CompletionResponse(
                                """
                                [
                                  {"id":"decision","description":"Explain the decision","toolFree":true,"parallelSafe":true},
                                  {"id":"rationale","description":"Summarize the rationale","toolFree":true,"parallelSafe":true}
                                ]
                                """.trimIndent()
                            )
                            "Synthesize specialist" in prompt -> {
                                synthesisPrompts += prompt
                                CompletionResponse("Combined explanation")
                            }
                            else -> CompletionResponse("Specialist explanation")
                        }
                    }
                )
                for ((useMemory, useHistory) in listOf(true to true, false to true, true to false, false to false)) {
                    settings.setUserProfile(previousName, previousPersona, previousProfile.copy(
                        memoryEnabled = useMemory, referenceChatHistory = useHistory
                    ))
                    synthesisPrompts.clear()
                    team.execute("Explain what we remember about $topic", "gpt-4o-mini", "gpt-4o-mini", context.cacheDir.path)
                        .collect()
                    val prompt = synthesisPrompts.single()
                    assertEquals(useMemory, "OMNI MEMORY (Auto-Injected)" in prompt)
                    assertEquals(useMemory, memoryText in prompt)
                    assertEquals(useHistory, "RETRIEVED ORIGINAL CHAT EXCERPTS" in prompt)
                    assertEquals(useHistory, historyText in prompt)
                }
            } finally {
                chats.chatSessionDao().deleteById(session)
            }
        } finally {
            settings.setUserProfile(previousName, previousPersona, previousProfile)
            database.close()
        }
    }
}
