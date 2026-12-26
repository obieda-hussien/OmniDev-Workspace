package com.omnidev.workspace

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.network.AutoRoutingCompletion
import com.omnidev.workspace.data.network.CompletionService
import com.omnidev.workspace.data.repository.AnalyticsRepository
import com.omnidev.workspace.data.repository.ApiKeyRepository
import com.omnidev.workspace.data.repository.ChatRepository
import com.omnidev.workspace.data.repository.SettingsRepository
import com.omnidev.workspace.data.tools.AgentBrainTools
import com.omnidev.workspace.data.tools.BuildDoctorTools
import com.omnidev.workspace.data.tools.CompositeToolManager
import com.omnidev.workspace.data.tools.EnvironmentSetupManager
import com.omnidev.workspace.data.tools.FileToolManager
import com.omnidev.workspace.data.tools.GodEyeProfilerTool
import com.omnidev.workspace.data.tools.MemoryManager
import com.omnidev.workspace.data.tools.ProgressiveTrustTool
import com.omnidev.workspace.data.tools.RepoContextTools
import com.omnidev.workspace.data.tools.RollbackTools
import com.omnidev.workspace.data.tools.ScriptRunnerTool
import com.omnidev.workspace.data.tools.ShizukuCommandTool
import com.omnidev.workspace.data.tools.VectorMemoryManager
import com.omnidev.workspace.domain.attachment.AttachmentProcessor
import com.omnidev.workspace.domain.engine.AgentConfig
import com.omnidev.workspace.domain.engine.AgentPipeline
import com.omnidev.workspace.domain.engine.SwarmOrchestrator
import com.omnidev.workspace.ui.chat.ChatViewModel

/** Independent composers share repositories and the established agent/tool stack. */
object WorkspaceChatRuntime {
    private val store = ViewModelStore()
    private var model: ChatViewModel? = null
    private val assistantStore = ViewModelStore()
    private var assistantModel: ChatViewModel? = null

    @Synchronized
    fun assistant(context: Context): ChatViewModel = assistantModel ?: create(context, assistantStore, true).also { assistantModel = it }

    @Synchronized
    fun get(context: Context): ChatViewModel {
        return model ?: create(context, store, false).also { model = it }
    }

    private fun create(context: Context, store: ViewModelStore, assistant: Boolean): ChatViewModel {
        val applicationContext = context.applicationContext
        val settingsRepository = SettingsRepository(applicationContext)
        val apiKeyRepository = ApiKeyRepository(applicationContext)
        val analyticsRepository = AnalyticsRepository(applicationContext)

        val database = OmniDevDatabase.getInstance(applicationContext)
        val chatRepository = ChatRepository(database.chatSessionDao(), database.chatMessageDao())
        val memoryManager = MemoryManager(database.knowledgeDao())
        // Persistent task state: only runs bound by the finish protocol use it; plain chat never does.
        val taskStateStore = com.omnidev.workspace.data.repository.roomTaskStateStore(database)
        val teamStateStore = com.omnidev.workspace.data.repository.roomTeamStateStore(database)
        com.omnidev.workspace.domain.taskstate.TaskRecoveryBootstrap.runOnce(taskStateStore,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)) {
            android.util.Log.i("TaskRecovery", it)
        }

        val fileToolManager = FileToolManager()
        val environmentSetupManager = if (com.omnidev.workspace.BuildConfig.ALLOW_AGENT) EnvironmentSetupManager else null
        val godEyeProfilerTool = if (com.omnidev.workspace.BuildConfig.ALLOW_DEEP_SECURITY) GodEyeProfilerTool(applicationContext, ShizukuCommandTool) else null
        val notionPublisherTool = com.omnidev.workspace.data.tools.NotionPublisherTool(settingsRepository)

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
            headlessBrowserManager = app.headlessBrowserManager,
            chatRepository = chatRepository,
            agentBrainTools = agentBrainTools,
            rollbackTools = rollbackTools,
            repoContextTools = repoContextTools,
            buildDoctorTools = buildDoctorTools,
            causalChainPlannerTool = app.causalChainPlannerTool,
            progressiveTrustTool = ProgressiveTrustTool(app.progressiveTrustEngine),
            scriptRunnerTool = if (com.omnidev.workspace.BuildConfig.ALLOW_AGENT) ScriptRunnerTool() else null
        )

        val completionService = CompletionService(settingsRepository)
        val autoCompletion = AutoRoutingCompletion(completionService, settingsRepository, apiKeyRepository,
            com.omnidev.workspace.data.network.RoomAutoModelPinStore(database.chatSessionDao()))
        val completionProvider: suspend (com.omnidev.workspace.data.model.CompletionRequest) -> com.omnidev.workspace.data.model.CompletionResponse =
            autoCompletion::invoke

        val agentPipeline = AgentPipeline(
            toolManager = toolManager,
            mcpRegistry = app.mcpRegistry,
            completionProvider = completionProvider,
            streamingCompletionProvider = { request, onChunk ->
                autoCompletion.stream(request, onChunk)
            },
            config = if (assistant) AgentConfig(maxIterations = 24, maxRetries = 2,
                enableParallelToolExecution = false, enableSelfReflection = false, toolExecutionTimeoutMs = 120_000L)
                else AgentConfig.THOROUGH.copy(
                    maxProviderRequests = AgentConfig.INTERACTIVE_MAX_PROVIDER_REQUESTS,
                    maxExecutionTimeMs = AgentConfig.INTERACTIVE_MAX_EXECUTION_MS
                ),
            apiKeyRepository = apiKeyRepository,
            memoryManager = memoryManager,
            smartLearningBridge = app.smartLearningBridge,
            analyticsRepository = analyticsRepository,
            toolEligibility = if (assistant) com.omnidev.workspace.data.tools.TierToolGate::denyReason else null,
            taskStateStore = taskStateStore
        )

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
            teamStateStore = teamStateStore
        )

        val autoHealBuildUseCase = com.omnidev.workspace.domain.engine.AutoHealBuildUseCase(
            agentPipeline = agentPipeline,
            settingsRepository = settingsRepository,
            apiKeyRepository = apiKeyRepository,
            toolManager = toolManager
        )

        val attachmentProcessor = AttachmentProcessor(applicationContext.contentResolver)
        return ViewModelProvider(store, viewModelFactory {
            initializer {
                ChatViewModel(
                    settingsRepository = settingsRepository,
                    agentPipeline = agentPipeline,
                    chatRepository = chatRepository,
                    attachmentProcessor = attachmentProcessor,
                    completionProvider = completionProvider,
                    streamingCompletionProvider = { request, onChunk ->
                        autoCompletion.stream(request, onChunk)
                    },
                    swarmOrchestrator = swarmOrchestrator,
                    apiKeyRepository = apiKeyRepository,
                    fileToolManager = fileToolManager,
                    autoHealBuildUseCase = autoHealBuildUseCase,
                    analyticsRepository = analyticsRepository,
                    compositeToolManager = toolManager,
                    assistantWorkspace = if (assistant) java.io.File(applicationContext.filesDir, "assistant_workspace").apply { mkdirs() }.absolutePath else null,
                    taskStateStore = taskStateStore,
                    teamStateStore = teamStateStore
                )
            }
        })[ChatViewModel::class.java]
    }
}
