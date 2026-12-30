package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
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
 * make, so every declared action is walked through [ToolCallPreflight] with the parameters that action needs.
 *
 * The inventory is derived from the source by `scripts/action_catalog.py`, from the same enumeration
 * `tool_catalog.py` uses, and Run Quality fails when the source moves away from it. It names the provider for each
 * tool, so this test keeps no list of its own: a tool joining the catalog is walked or explained by construction. A
 * tool it cannot build carries `needs=` saying what walking it would take.
 */
class ActionCatalogContractTest {
    private data class Entry(
        val tool: String,
        val actions: List<String>,
        val conditional: Map<String, List<String>>,
        val provider: String?,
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
                    .filter { '=' in it }
                    .associate { it.substringBefore('=') to it.substringAfter('=') }
                Entry(
                    tool = tool,
                    actions = fields["actions"].orEmpty().split(',').filter { it.isNotEmpty() },
                    conditional = fields["conditional"].orEmpty()
                        .split(';').filter { it.isNotEmpty() }
                        .associate { it.substringBefore('=') to it.substringAfter('=').split('|').filter { a -> a.isNotEmpty() } },
                    provider = fields["provider"],
                    needs = fields["needs"],
                )
            }
            .toList()
    }

    /**
     * The definitions a provider object declares, loaded by name so this test needs no list of providers and no
     * compile-time dependency on a flavor it is not built for. A provider from another flavor is simply not here.
     */
    private fun definitionsOf(provider: String): List<ToolDefinition>? {
        val type = try {
            Class.forName(provider)
        } catch (_: ClassNotFoundException) {
            return null
        }
        val instance = type.declaredFields.firstOrNull { it.name == "INSTANCE" }
            ?.apply { isAccessible = true }?.get(null)
        for (name in listOf("getToolDefinitions", "getDefinitions", "getToolDefs", "definitions", "definition")) {
            val method = type.methods.firstOrNull { it.name == name } ?: continue
            val result = runCatching { method.invoke(instance) }.getOrNull() ?: continue
            return when (result) {
                is ToolDefinition -> listOf(result)
                is List<*> -> result.filterIsInstance<ToolDefinition>()
                else -> continue
            }
        }
        error("$provider declares no tool definitions")
    }

    private fun definitions(entries: List<Entry>): Map<String, ToolDefinition> {
        val built = linkedMapOf<String, ToolDefinition>()
        for (entry in entries) {
            val provider = entry.provider ?: continue
            definitionsOf(provider)?.forEach { built[it.name] = it }
        }
        return built
    }

    /** The parameters every action of this tool needs, which are part of the call shape rather than of an action. */
    private fun shared(definition: ToolDefinition): Map<String, String> =
        definition.parameters
            .filter { it.required && it.requiredForActions.isEmpty() && it.name != "action" }
            .associate { it.name to "x" }

    /** The parameters this action needs, so a valid call for it can be built and a control call can leave one out. */
    private fun own(definition: ToolDefinition, action: String): Map<String, String> =
        definition.parameters
            .filter { it.name != "action" && it.requiredForActions.contains(action) }
            .associate { it.name to "x" }

    private fun call(tool: String, action: String, arguments: Map<String, String>) =
        ToolCall("walk", tool, mapOf("action" to action) + arguments)

    private fun walked(): Pair<List<Entry>, Map<String, ToolDefinition>> {
        val entries = inventory().filter { it.needs == null }
        return entries to definitions(entries)
    }

    @Test fun `every declared action is callable with the parameters that action needs`() {
        val (entries, definitions) = walked()
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: error("${entry.tool} is in the inventory but ${entry.provider} does not declare it")
            val guard = ToolCallPreflight(listOf(definition))
            for (action in entry.actions) {
                val refused = guard.check(call(entry.tool, action, shared(definition) + own(definition, action)))
                assertNull("${entry.tool} refuses its own declared action $action: ${refused?.output}", refused)
            }
        }
    }

    @Test fun `an action-specific parameter is required only for its own actions`() {
        val (entries, definitions) = walked()
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: error("${entry.tool} is in the inventory but ${entry.provider} does not declare it")
            val guard = ToolCallPreflight(listOf(definition))
            for ((parameter, actions) in entry.conditional) {
                for (action in actions.filter { it in entry.actions }) {
                    val without = own(definition, action) - parameter
                    val refused = guard.check(call(entry.tool, action, shared(definition) + without))
                    assertNotNull("${entry.tool} accepts $action without $parameter", refused)
                    assertTrue(
                        "${entry.tool} refuses $action but never names $parameter: ${refused!!.output}",
                        refused.output.contains(parameter)
                    )
                }
                for (action in entry.actions - actions.toSet()) {
                    // Everything else that action needs is supplied, so only this parameter is under test.
                    val accepted = guard.check(call(entry.tool, action, shared(definition) + own(definition, action)))
                    assertNull("${entry.tool} requires $parameter for $action, which does not use it: ${accepted?.output}", accepted)
                }
            }
        }
    }

    @Test fun `an action outside the list is refused by name`() {
        val (entries, definitions) = walked()
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: error("${entry.tool} is in the inventory but ${entry.provider} does not declare it")
            val refused = ToolCallPreflight(listOf(definition))
                .check(call(entry.tool, "not_an_action", shared(definition)))
            assertNotNull("${entry.tool} accepts an action it does not declare", refused)
            assertTrue(
                "${entry.tool} refuses an invented action without naming a real one: ${refused!!.output}",
                entry.actions.any { refused.output.contains(it) }
            )
        }
    }
}
