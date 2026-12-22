package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.network.AutoRoutingCompletion
import com.omnidev.workspace.data.network.CompletionService
import com.omnidev.workspace.data.repository.AnalyticsRepository
import com.omnidev.workspace.data.repository.ApiKeyRepository
import com.omnidev.workspace.data.repository.ChatRepository
import com.omnidev.workspace.data.repository.SettingsRepository
import com.omnidev.workspace.data.tools.AgentBrainTools
import com.omnidev.workspace.data.tools.BuildDoctorTools
import com.omnidev.workspace.data.tools.ProgressiveTrustTool
import com.omnidev.workspace.data.tools.ScriptRunnerTool
import com.omnidev.workspace.data.tools.CompositeToolManager
import com.omnidev.workspace.data.tools.EnvironmentSetupManager
import com.omnidev.workspace.data.tools.FileToolManager
import com.omnidev.workspace.data.tools.GodEyeProfilerTool
import com.omnidev.workspace.data.tools.MemoryManager
import com.omnidev.workspace.data.tools.RepoContextTools
import com.omnidev.workspace.data.tools.RollbackTools
import com.omnidev.workspace.data.tools.ShizukuCommandTool
import com.omnidev.workspace.data.tools.VectorMemoryManager
import com.omnidev.workspace.domain.engine.AgentConfig
import com.omnidev.workspace.domain.engine.AgentPipeline
import com.omnidev.workspace.domain.engine.SwarmOrchestrator
import android.content.Context
import com.omnidev.workspace.OmniDevApp

/** Application-context dependencies for a run, independent of an Activity lifecycle. */
class AgentRuntime(context: Context, restrictedEffects: Boolean = false) {
    private val applicationContext = context.applicationContext
    val settingsRepository = SettingsRepository(applicationContext)
    val apiKeyRepository = ApiKeyRepository(applicationContext)
    val analyticsRepository = AnalyticsRepository(applicationContext)

        // Room database — single instance per process
    val database = OmniDevDatabase.getInstance(applicationContext)
    val chatRepository = ChatRepository(database.chatSessionDao(), database.chatMessageDao())
    val memoryManager = MemoryManager(database.knowledgeDao())

        // Composite tool manager: file tools + memory + system assistant + build environment
    val fileToolManager = FileToolManager()
    val environmentSetupManager = if (com.omnidev.workspace.BuildConfig.ALLOW_AGENT) EnvironmentSetupManager else null
    val godEyeProfilerTool = if (com.omnidev.workspace.BuildConfig.ALLOW_DEEP_SECURITY) GodEyeProfilerTool(applicationContext, ShizukuCommandTool) else null
    val notionPublisherTool = com.omnidev.workspace.data.tools.NotionPublisherTool(settingsRepository)

        // ── Agent Brain 2.0 + Action Insurance + Repo Context + Build Doctor Pro ──
        // Engines are initialized in OmniDevApp.onCreate(); capture and wrap their references here.
        // Expose them as tools through the agent's ReAct loop.
    val app = OmniDevApp.instance
    val agentBrainTools = AgentBrainTools(
            reflexion = app.reflexionEngine,
            episodic = app.episodicMemoryStore
        )
    val rollbackTools = RollbackTools(app.rollbackManager)
    val repoContextTools = RepoContextTools(app.repoIndexer, app.repoContextEngine)
    val buildDoctorTools = BuildDoctorTools(app.buildDoctorPro)

    val toolManager = CompositeToolManager(
            fileToolManager = fileToolManager,
            memoryManager = memoryManager,
            context = applicationContext,
            environmentSetupManager = environmentSetupManager,
            settingsRepository = settingsRepository,
            godEyeProfilerTool = godEyeProfilerTool,

            notionPublisherTool = notionPublisherTool,
            vectorMemoryManager = VectorMemoryManager(database.knowledgeDao()),
            apiKeyRepository = apiKeyRepository,
            headlessBrowserManager = OmniDevApp.instance.headlessBrowserManager,
            chatRepository = chatRepository,
            agentBrainTools = agentBrainTools,
            rollbackTools = rollbackTools,
            repoContextTools = repoContextTools,
            buildDoctorTools = buildDoctorTools,
            causalChainPlannerTool = app.causalChainPlannerTool,
            progressiveTrustTool = ProgressiveTrustTool(app.progressiveTrustEngine),
            scriptRunnerTool = if (com.omnidev.workspace.BuildConfig.ALLOW_AGENT) ScriptRunnerTool() else null
        )

        // Real HTTP completion provider
    val completionService = CompletionService(settingsRepository)
        val autoCompletion = AutoRoutingCompletion(completionService, settingsRepository, apiKeyRepository,
            com.omnidev.workspace.data.network.RoomAutoModelPinStore(database.chatSessionDao()))
    val completionProvider: suspend (com.omnidev.workspace.data.model.CompletionRequest) -> com.omnidev.workspace.data.model.CompletionResponse =
            autoCompletion::invoke

    val agentPipeline = AgentPipeline(
            toolManager = toolManager,
            mcpRegistry = if (restrictedEffects) null else app.mcpRegistry,
            completionProvider = completionProvider,
            streamingCompletionProvider = { request, onChunk ->
                autoCompletion.stream(request, onChunk)
            },
            config = AgentConfig.THOROUGH,
            apiKeyRepository = apiKeyRepository,
            memoryManager = memoryManager,
            smartLearningBridge = app.smartLearningBridge,
            analyticsRepository = analyticsRepository
        )

        // Swarm orchestrator for Team Agents mode
    val swarmOrchestrator = SwarmOrchestrator(
            toolManager = toolManager,
            completionProvider = completionProvider,
            apiKeyRepository = apiKeyRepository,
            memoryManager = memoryManager,
            smartLearningBridge = app.smartLearningBridge,
            streamingCompletionProvider = { request, onChunk ->
                autoCompletion.stream(request, onChunk)
            },
            analyticsRepository = analyticsRepository,
            teamStateStore = com.omnidev.workspace.data.repository.roomTeamStateStore(database),
            allowRemoteTools = !restrictedEffects
        )


}
