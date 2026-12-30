package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.accessibility.SemanticUITool
import com.omnidev.workspace.data.autopilot.AutopilotArmTool
import com.omnidev.workspace.data.ipc.OmniCoreAgentTool
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.AdvancedFileTools
import com.omnidev.workspace.data.tools.AgentRuntimeTool
import com.omnidev.workspace.data.tools.AppManagerTool
import com.omnidev.workspace.data.tools.DesktopLinkTool
import com.omnidev.workspace.data.tools.GitManagerTool
import com.omnidev.workspace.data.tools.GoogleDriveTool
import com.omnidev.workspace.data.tools.GoogleEditorsTool
import com.omnidev.workspace.data.tools.MediaGenerationTool
import com.omnidev.workspace.data.tools.NetworkMonitorTool
import com.omnidev.workspace.data.tools.OemSystemTools
import com.omnidev.workspace.data.tools.OmniExecutionDiagnostics
import com.omnidev.workspace.data.tools.OmniLinkTool
import com.omnidev.workspace.data.tools.PackageInstallerTool
import com.omnidev.workspace.data.tools.PlannerTool
import com.omnidev.workspace.data.tools.PythonRuntimeManager
import com.omnidev.workspace.data.tools.QualitySecurityTool
import com.omnidev.workspace.data.tools.SystemPowerTool
import com.omnidev.workspace.data.tools.SystemSettingsTool
import com.omnidev.workspace.data.tools.TaskSchedulerTool
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolDownloaderEngine
import com.omnidev.workspace.data.tools.UIReplicaPipelineTool
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog's own rule, instead of one tool's example.
 *
 * A tool that takes an action must describe each action's own parameters: the actions in `allowedValues`, so an
 * invented action is refused by name, and each action-specific parameter in `requiredForActions`, so it is required
 * only for the actions that use it. The model must be able to make the call the runtime's own guidance tells it to
 * make, so every declared action is walked through [ToolCallPreflight] with only its own parameters.
 *
 * `scripts/action_catalog.py` derives the inventory from the same enumeration `tool_catalog.py` uses and fails when
 * the source moves away from it, so a new action tool cannot join the catalog without being walked here. A tool this
 * JVM test cannot build carries `needs=` in the inventory saying what walking it would take.
 */
class ActionCatalogContractTest {
    private data class Entry(
        val tool: String,
        val actions: List<String>,
        val conditional: Map<String, List<String>>,
        val needs: String?,
    )

    private fun inventory(): List<Entry> {
        val text = javaClass.classLoader.getResourceAsStream("action-catalog.txt")
            ?.bufferedReader()?.use { it.readText() }
            ?: error("action-catalog.txt is missing; run python3 scripts/action_catalog.py --write")
        return text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val tool = line.substringBefore(' ')
                val fields = line.removePrefix(tool).trim().split(' ')
                    .mapNotNull { part -> part.substringBefore('=', "").takeIf { it.isNotEmpty() }?.let { it to part.substringAfter('=', "") } }
                    .toMap()
                Entry(
                    tool = tool,
                    actions = fields.getValue("actions").split(',').filter { it.isNotEmpty() },
                    conditional = fields["conditional"].orEmpty()
                        .split(';').filter { it.isNotEmpty() }
                        .associate { it.substringBefore('=') to it.substringAfter('=').split('|').filter { a -> a.isNotEmpty() } },
                    needs = fields["needs"],
                )
            }
            .toList()
    }

    /** Every provider that declares actions, built the way the app builds it. */
    private fun definitions(): Map<String, ToolDefinition> {
        val sources: List<() -> List<ToolDefinition>> = listOf(
            { AgentRuntimeTool.getToolDefinitions() },
            { AdvancedFileTools.getToolDefinitions() },
            { AppManagerTool.getToolDefinitions() },
            { AutopilotArmTool.definitions() },
            { DesktopLinkTool.getToolDefinitions() },
            { GitManagerTool.getToolDefinitions() },
            { GoogleDriveTool.definitions() },
            { GoogleEditorsTool.definitions() },
            { MediaGenerationTool.definition().let { listOf(it) } },
            { NetworkMonitorTool.getToolDefinitions() },
            { OemSystemTools.definitions() },
            { OmniCoreAgentTool.getToolDefinitions() },
            { OmniExecutionDiagnostics.getToolDefinitions() },
            { OmniLinkTool.getToolDefinitions() },
            { PackageInstallerTool.getToolDefinitions() },
            { PlannerTool.getToolDefinitions() },
            { PythonRuntimeManager.getToolDefinitions() },
            { QualitySecurityTool.getToolDefinitions() },
            { SemanticUITool.getToolDefinitions() },
            { SystemPowerTool.getToolDefinitions() },
            { SystemSettingsTool.getToolDefinitions() },
            { TaskSchedulerTool.getToolDefinitions() },
            { ToolDownloaderEngine.getToolDefinitions() },
            { UIReplicaPipelineTool.getToolDefinitions() },
        )
        val built = linkedMapOf<String, ToolDefinition>()
        val failed = mutableListOf<String>()
        for (source in sources) {
            try {
                source().forEach { built[it.name] = it }
            } catch (error: Throwable) {
                failed += error::class.java.simpleName
            }
        }
        assertTrue("A provider failed to build: $failed", failed.isEmpty())
        return built
    }

    private fun call(action: String, arguments: Map<String, String>) =
        ToolCall("walk", "", mapOf("action" to action) + arguments)

    @Test fun `every declared action is callable with only its own parameters`() {
        val definitions = definitions()
        val unwalked = mutableListOf<String>()
        for (entry in inventory()) {
            if (entry.needs != null) {
                unwalked += "${entry.tool} (${entry.needs})"
                continue
            }
            val definition = definitions[entry.tool] ?: error("${entry.tool} is in the inventory but no provider declares it")
            val guard = ToolCallPreflight(listOf(definition))
            // Parameters every action needs are part of the call shape; action-specific ones are not.
            val shared = definition.parameters.filter { it.required && it.requiredForActions.isEmpty() && it.name != "action" }
                .associate { it.name to "x" }
            for (action in entry.actions) {
                val refused = guard.check(call(action, shared).copy(name = entry.tool))
                assertNull("${entry.tool} refuses its own declared action $action: ${refused?.output}", refused)
            }
        }
        assertTrue("These tools were not walked: $unwalked", unwalked.isEmpty())
    }

    @Test fun `an action-specific parameter is required only for its own actions`() {
        val definitions = definitions()
        for (entry in inventory()) {
            if (entry.needs != null) continue
            val definition = definitions[entry.tool] ?: error("${entry.tool} is in the inventory but no provider declares it")
            val guard = ToolCallPreflight(listOf(definition))
            val shared = definition.parameters.filter { it.required && it.requiredForActions.isEmpty() && it.name != "action" }
                .associate { it.name to "x" }
            for ((parameter, actions) in entry.conditional) {
                for (action in actions) {
                    val refused = guard.check(call(action, shared).copy(name = entry.tool))
                    assertNotNull("${entry.tool} accepts $action without $parameter", refused)
                    assertTrue(
                        "${entry.tool} refuses $action but never names $parameter: ${refused?.output}",
                        refused!!.output.contains(parameter)
                    )
                }
                for (action in entry.actions - actions.toSet()) {
                    val other = definition.parameters.filter {
                        it.name != parameter && it.required && it.requiredForActions.isEmpty() && it.name != "action"
                    }.associate { it.name to "x" }
                    val accepted = guard.check(call(action, other).copy(name = entry.tool))
                    assertNull("${entry.tool} requires $parameter for $action, which does not use it: ${accepted?.output}", accepted)
                }
            }
        }
    }

    @Test fun `an action outside the list is refused by name`() {
        val definitions = definitions()
        for (entry in inventory()) {
            if (entry.needs != null) continue
            val definition = definitions[entry.tool] ?: error("${entry.tool} is in the inventory but no provider declares it")
            val refused = ToolCallPreflight(listOf(definition))
                .check(call("not_an_action", emptyMap()).copy(name = entry.tool))
            assertNotNull("${entry.tool} accepts an action it does not declare", refused)
            assertTrue(
                "${entry.tool} refuses an invented action without naming a real one: ${refused!!.output}",
                entry.actions.any { refused.output.contains(it) }
            )
        }
    }
}
