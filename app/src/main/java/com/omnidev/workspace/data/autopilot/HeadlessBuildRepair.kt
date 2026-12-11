package com.omnidev.workspace.data.autopilot

import android.content.Context
import android.util.AtomicFile
import com.omnidev.workspace.domain.engine.AgentRuntime
import com.omnidev.workspace.domain.engine.AutoHealBuildUseCase
import com.omnidev.workspace.domain.engine.BuildLoopEvidence
import com.omnidev.workspace.domain.engine.BuildRepairLoop
import kotlinx.coroutines.flow.Flow
import java.io.File

/** How an unattended build repair ended, and what the run record should say about it. */
internal sealed interface BuildRepairOutcome {
    /** The state the run is recorded in when the repair is the whole run. */
    val state: String

    data class Succeeded(val attempt: Int, val output: String) : BuildRepairOutcome {
        override val state: String get() = BuildRepairOutcome.STATE_COMPLETED
    }

    data class Exhausted(val attempts: Int, val errors: String) : BuildRepairOutcome {
        override val state: String get() = BuildRepairOutcome.STATE_FAILED
    }

    data class Stopped(val attempt: Int, val reason: String) : BuildRepairOutcome {
        override val state: String get() = BuildRepairOutcome.STATE_FAILED
    }

    companion object {
        const val STATE_COMPLETED = "completed"
        const val STATE_FAILED = "failed"
    }
}

/** The one line the run reports: what happened, never a build log. */
internal fun BuildRepairOutcome.summary(): String = when (this) {
    is BuildRepairOutcome.Succeeded -> "Build passed after $attempt attempt(s)."
    is BuildRepairOutcome.Exhausted -> "Build still failing after $attempts attempt(s); the run reports it instead of retrying."
    is BuildRepairOutcome.Stopped -> "Build repair stopped at attempt $attempt: $reason."
}

/**
 * Runs the build repair loop as an unattended run's work.
 *
 * The loop is the same one the chat screen runs, with the same five-attempt cap and the same stop
 * on the first result that is not a build error. What it adds is a run token, so the attempts are
 * recorded against the run and a resumed run does not start over, and a final outcome the run can
 * be recorded and reported with.
 */
internal class HeadlessBuildRepair(
    private val events: (scope: String, command: String, token: String) -> Flow<AutoHealBuildUseCase.BuildEvent>,
    private val evidence: BuildLoopEvidence? = null,
) {
    suspend fun run(
        token: String,
        scope: String,
        command: String,
        onProgress: suspend (String) -> Unit = {},
    ): BuildRepairOutcome {
        var succeeded: BuildRepairOutcome.Succeeded? = null
        var attempts = 0
        var lastErrors = ""
        events(scope, command, token).collect { event ->
            when (event) {
                is AutoHealBuildUseCase.BuildEvent.BuildAttempt -> {
                    attempts = event.attempt
                    onProgress("Build attempt ${event.attempt}/${event.maxRetries}")
                }
                is AutoHealBuildUseCase.BuildEvent.BuildSuccess ->
                    succeeded = BuildRepairOutcome.Succeeded(event.attempt, event.output)
                is AutoHealBuildUseCase.BuildEvent.BuildFailed -> lastErrors = event.errors
                is AutoHealBuildUseCase.BuildEvent.FixAttempt -> onProgress("Fixing after attempt ${event.attempt}")
                is AutoHealBuildUseCase.BuildEvent.FixApplied -> onProgress("Fix applied after attempt ${event.attempt}")
                is AutoHealBuildUseCase.BuildEvent.FixFailed -> onProgress("Fix failed after attempt ${event.attempt}")
                is AutoHealBuildUseCase.BuildEvent.LoopExhausted -> attempts = event.totalAttempts
                is AutoHealBuildUseCase.BuildEvent.AgentProgress -> Unit
            }
        }
        succeeded?.let { return it }
        // The loop writes why it ended, so a stop is reported as a stop and not as a spent budget.
        val recorded = evidence?.result(token)
        val stoppedReason = recorded
            ?.takeIf { it.startsWith(STOPPED_PREFIX) }
            ?.removePrefix(STOPPED_PREFIX)
            ?.trim()
        return if (stoppedReason != null) {
            BuildRepairOutcome.Stopped(attempts.coerceAtLeast(1), stoppedReason)
        } else {
            BuildRepairOutcome.Exhausted(attempts.coerceAtLeast(1), lastErrors)
        }
    }

    private companion object {
        const val STOPPED_PREFIX = "stopped:"
    }
}

private const val EVIDENCE_FILE_NAME = "omni-build-repair-evidence-v1.json"

/**
 * One repair run's wiring: this app's real build and agent, its attempts kept on disk under the run
 * token so an interrupted run resumes at the attempt it reached, and a tool guard so the fix can
 * never reach the remote.
 */
internal class HeadlessBuildRepairSession(context: Context) {
    private val app = context.applicationContext
    private val runtime = AgentRuntime(app)
    private val evidence = evidenceStore(app)
    private val guarded = BuildRepairToolGuard(runtime.toolManager)

    /**
     * The fix agent runs on its own pipeline, built with the guarded tool manager. Reusing the
     * runtime's pipeline would hand the fix every tool the app has, guard or no guard.
     */
    private val autoCompletion = com.omnidev.workspace.data.network.AutoRoutingCompletion(
        com.omnidev.workspace.data.network.CompletionService(runtime.settingsRepository),
        runtime.settingsRepository,
        runtime.apiKeyRepository,
        com.omnidev.workspace.data.network.RoomAutoModelPinStore(runtime.database.chatSessionDao()),
    )

    private val pipeline = com.omnidev.workspace.domain.engine.AgentPipeline(
        toolManager = guarded,
        mcpRegistry = com.omnidev.workspace.OmniDevApp.instance.mcpRegistry,
        completionProvider = autoCompletion::invoke,
        streamingCompletionProvider = { request, onChunk -> autoCompletion.stream(request, onChunk) },
        config = com.omnidev.workspace.domain.engine.AgentConfig.THOROUGH,
        apiKeyRepository = runtime.apiKeyRepository,
        memoryManager = runtime.memoryManager,
        smartLearningBridge = com.omnidev.workspace.OmniDevApp.instance.smartLearningBridge,
        analyticsRepository = runtime.analyticsRepository,
    )

    private val useCase = AutoHealBuildUseCase(
        agentPipeline = pipeline,
        settingsRepository = runtime.settingsRepository,
        apiKeyRepository = runtime.apiKeyRepository,
        toolManager = guarded,
    )

    /** The loop itself, sharing the chat-screen use case, its five attempts and its stop rule. */
    val repair: HeadlessBuildRepair = HeadlessBuildRepair(
        events = { scope, command, token ->
            useCase.executeWith(
                scopePath = scope,
                buildCommand = command,
                maxRetries = BuildRepairLoop.MAX_ATTEMPTS,
                token = token,
                evidence = evidence,
            )
        },
        evidence = evidence,
    )

    /**
     * What the run leaves behind for the user to decide on: the changed paths and a diff summary,
     * read only. No commit, no push and no merge is issued here.
     */
    suspend fun changedFiles(directory: String): String {
        val quoted = "'" + directory.replace("'", "'\\''") + "'"
        val result = runCatching {
            guarded.executeTool(
                name = "advanced_terminal",
                arguments = mapOf(
                    "action" to "exec",
                    "command" to "git -C $quoted status --porcelain; git -C $quoted diff --stat",
                    "cwd" to directory,
                ),
                scopePath = directory,
            )
        }.getOrNull() ?: return ""
        return if (result.isError) "" else result.output.trim().take(2_000)
    }

    private companion object {
        fun evidenceStore(app: Context): BuildLoopEvidenceStore {
            val file = AtomicFile(File(app.noBackupFilesDir, EVIDENCE_FILE_NAME))
            return BuildLoopEvidenceStore(
                readSnapshot = { runCatching { file.readFully().toString(Charsets.UTF_8) }.getOrNull() },
                writeSnapshot = { payload ->
                    val stream = file.startWrite()
                    try {
                        stream.write(payload.toByteArray(Charsets.UTF_8))
                        stream.fd.sync()
                        file.finishWrite(stream)
                    } catch (failure: Exception) {
                        file.failWrite(stream)
                        throw failure
                    }
                },
            )
        }
    }
}
