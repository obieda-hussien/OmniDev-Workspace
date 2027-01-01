package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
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
        val alternatives: Map<String, List<String>>,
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
                    alternatives = fields["alternatives"].orEmpty()
                        .split(';').filter { it.isNotEmpty() }
                        .associate { it.substringBefore('=') to it.substringAfter('=').split('~').filter { a -> a.isNotEmpty() } },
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
        val found = mutableListOf<ToolDefinition>()
        for (name in listOf("getToolDefinitions", "getDefinitions", "getToolDefs", "definitions", "definition")) {
            val method = type.methods.firstOrNull { it.name == name } ?: continue
            when (val result = runCatching { method.invoke(instance) }.getOrNull()) {
                is ToolDefinition -> found += result
                is List<*> -> found += result.filterIsInstance<ToolDefinition>()
            }
        }
        // A flavor may carry its own class under the same name with no tool definitions; that tool is walked in the
        // flavor that declares it, and this run says so rather than failing on another flavor's stub.
        if (found.isEmpty()) {
            println("action contract: $provider declares no tool definitions in this flavor; skipped")
            return null
        }
        return found
    }

    private fun definitions(entries: List<Entry>): Map<String, ToolDefinition> {
        val built = linkedMapOf<String, ToolDefinition>()
        for (entry in entries) {
            val provider = entry.provider ?: continue
            definitionsOf(provider)?.forEach { built[it.name] = it }
        }
        return built
    }

    /** A value the parameter's own schema accepts, so a refusal is about the action and not about this placeholder. */
    private fun value(parameter: ToolParameter): String = when {
        parameter.allowedValues.isNotEmpty() -> parameter.allowedValues.first()
        parameter.type.lowercase() in setOf("integer", "number") -> "1"
        parameter.type.lowercase() == "boolean" -> "true"
        parameter.type.lowercase() == "object" -> "{}"
        parameter.type.lowercase() == "array" -> "[]"
        else -> "x"
    }

    /** The parameters every action of this tool needs, which are part of the call shape rather than of an action. */
    private fun shared(definition: ToolDefinition): Map<String, String> =
        definition.parameters
            .filter { it.required && it.requiredForActions.isEmpty() && it.name != "action" }
            .associate { it.name to value(it) }

    /** The parameters this action needs, so a valid call for it can be built and a control call can leave one out. */
    private fun own(definition: ToolDefinition, action: String): Map<String, String> =
        definition.parameters
            .filter { it.name != "action" && it.requiredForActions.contains(action) }
            .associate { it.name to value(it) }

    private fun call(tool: String, action: String, arguments: Map<String, String>) =
        ToolCall("walk", tool, mapOf("action" to action) + arguments)

    private fun walked(): Pair<List<Entry>, Map<String, ToolDefinition>> {
        val entries = inventory().filter { it.needs == null }
        return entries to definitions(entries)
    }

    @Test fun `every declared action is callable with the parameters that action needs`() {
        val (entries, definitions) = walked()
        val problems = mutableListOf<String>()
        var walkedCount = 0
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: continue
            walkedCount += 1
            val guard = ToolCallPreflight(listOf(definition))
            for (action in entry.actions) {
                val refused = guard.check(call(entry.tool, action, shared(definition) + own(definition, action)))
                if (refused != null) problems += "${entry.tool} refuses its own declared action $action: ${refused.output}"
            }
        }
        assertTrue("only $walkedCount tools were walked", walkedCount >= 20)
        report(problems)
    }

    @Test fun `an action-specific parameter is required only for its own actions`() {
        val (entries, definitions) = walked()
        val problems = mutableListOf<String>()
        var walkedCount = 0
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: continue
            walkedCount += 1
            val guard = ToolCallPreflight(listOf(definition))
            for ((parameter, actions) in entry.conditional) {
                for (action in actions.filter { it in entry.actions }) {
                    val without = own(definition, action) - parameter
                    val refused = guard.check(call(entry.tool, action, shared(definition) + without))
                    if (refused == null) problems += "${entry.tool} accepts $action without $parameter"
                    else if (!refused.output.contains(parameter)) {
                        problems += "${entry.tool} refuses $action but never names $parameter: ${refused.output}"
                    }
                }
                for (action in entry.actions - actions.toSet()) {
                    // Everything else that action needs is supplied, so only this parameter is under test.
                    val accepted = guard.check(call(entry.tool, action, shared(definition) + own(definition, action)))
                    if (accepted != null) problems += "${entry.tool} requires $parameter for $action, which does not use it: ${accepted.output}"
                }
            }
        }
        report(problems)
    }

    /**
     * The other direction of the same rule: a conversion must not refuse a call that worked before it. Models emit
     * an action in caps or with a stray space, and every tool lowercases and trims before dispatch, so those calls
     * were valid yesterday and have to stay valid - and still carry the parameters their action needs.
     */
    @Test fun `a declared action is accepted in the spellings a model emits`() {
        val (entries, definitions) = walked()
        val problems = mutableListOf<String>()
        var checked = 0
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: continue
            val guard = ToolCallPreflight(listOf(definition))
            for (action in entry.actions) {
                for (spelling in listOf(action.uppercase(), " $action ", action.replaceFirstChar { it.uppercase() })) {
                    checked += 1
                    val refused = guard.check(call(entry.tool, spelling, shared(definition) + own(definition, action)))
                    if (refused != null) {
                        problems += "${entry.tool} refuses its declared action written as '$spelling': ${refused.output}"
                        continue
                    }
                    val own0 = own(definition, action)
                    if (own0.isEmpty()) continue
                    val missing = guard.check(call(entry.tool, spelling, shared(definition) + (own0 - own0.keys.first())))
                    if (missing == null) problems += "${entry.tool} accepts $action written as '$spelling' without ${own0.keys.first()}"
                }
            }
        }
        assertTrue("no spellings were walked", checked > 0)
        report(problems)
    }

    @Test fun `a parameter is satisfied by the name the tool also reads`() {
        val (entries, definitions) = walked()
        val problems = mutableListOf<String>()
        var checked = 0
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: continue
            val guard = ToolCallPreflight(listOf(definition))
            for ((parameter, aliases) in entry.alternatives) {
                for (action in entry.conditional[parameter].orEmpty().filter { it in entry.actions }) {
                    for (alias in aliases) {
                        checked += 1
                        val without = own(definition, action) - parameter + (alias to "x")
                        val refused = guard.check(call(entry.tool, action, shared(definition) + without))
                        if (refused != null) problems += "${entry.tool} refuses $action supplied as $alias: ${refused.output}"
                    }
                }
            }
        }
        assertTrue("no alternatives were walked", checked > 0)
        report(problems)
    }

    @Test fun `an action outside the list is refused by name`() {
        val (entries, definitions) = walked()
        val problems = mutableListOf<String>()
        var walkedCount = 0
        for (entry in entries) {
            val definition = definitions[entry.tool] ?: continue
            walkedCount += 1
            val refused = ToolCallPreflight(listOf(definition))
                .check(call(entry.tool, "not_an_action", shared(definition)))
            if (refused == null) problems += "${entry.tool} accepts an action it does not declare"
            else if (entry.actions.none { refused.output.contains(it) }) {
                problems += "${entry.tool} refuses an invented action without naming a real one: ${refused.output}"
            }
        }
        report(problems)
    }

    /**
     * The contradiction that makes every other check in this file quiet: `required` defaults to true, so a parameter
     * declared with `requiredForActions` and no `required = false` is required for every action, and the conditional
     * list beside it says nothing. Preflight then refuses each action for the other actions' parameters, so the tool
     * refuses the calls it accepted before the conversion - and this file's own walks only see it as a wall of
     * refusals. Read every definition the catalog names a provider for, including the entries its `needs=` line keeps
     * out of the walk, so the check reaches a tool before it is converted rather than after. A tool declared inline in
     * a manager class has no provider to name and stays out of reach; its `needs=` line is where that is written.
     */
    @Test fun `a parameter required for every action does not also name the actions it is for`() {
        val definitions = definitions(inventory())
        val problems = mutableListOf<String>()
        for ((tool, definition) in definitions) {
            for (parameter in definition.parameters) {
                if (parameter.required && parameter.requiredForActions.isNotEmpty()) {
                    problems += "$tool declares ${parameter.name} required for every action and also limits it to " +
                        "${parameter.requiredForActions.joinToString()}; add required = false so the limit means something"
                }
            }
        }
        assertTrue("no definitions were read", definitions.isNotEmpty())
        report(problems)
    }

    /**
     * The same lie in the other direction: a requirement naming an action the tool never declares is a requirement
     * that can never fire, so the parameter it was meant to guard stays optional for every real action. The declared
     * list is read from the definition, not from the catalog's text, because five tools build it from an expression
     * (`listOf(...) + mutations`, an action map's keys) and a literal reading would miss what they resolve to.
     */
    @Test fun `an action requirement names only actions the tool declares`() {
        val definitions = definitions(inventory())
        val problems = mutableListOf<String>()
        for ((tool, definition) in definitions) {
            val declared = definition.parameters
                .firstOrNull { it.name == "action" || it.name == "operation" }?.allowedValues.orEmpty()
            if (declared.isEmpty()) continue
            // Compared the way preflight compares them: the action a call carries is trimmed and lowercased before
            // it is matched against `requiredForActions`, and `allowedValues` is matched ignoring case. A tool that
            // writes `READ` in one list and `read` in the other works at runtime, so it must not fail here.
            val runtimeForm = declared.map { it.trim().lowercase() }.toSet()
            for (parameter in definition.parameters) {
                for (action in parameter.requiredForActions) {
                    val canonical = action.trim().lowercase()
                    if (canonical !in runtimeForm) {
                        problems += "$tool requires ${parameter.name} for '$action', which it never declares; " +
                            "declared: ${declared.joinToString()}"
                    } else if (action != canonical) {
                        // Preflight lowercases and trims the action a call carries and then asks whether that exact
                        // value is in this list, so a requirement written in any other form can never match: the
                        // parameter stays optional at runtime even though the schema says it is required.
                        problems += "$tool requires ${parameter.name} for '$action', which is not the form preflight " +
                            "compares - write it as '$canonical' or the requirement never fires"
                    }
                }
            }
        }
        assertTrue("no definitions were read", definitions.isNotEmpty())
        report(problems)
    }

    /** Every problem in one failure, printed first: a CI log has to say which tool and why, not just a line number. */
    private fun report(problems: List<String>) {
        problems.forEach { println("action contract: $it") }
        val summary = problems.joinToString(separator = "\n", prefix = "${problems.size} action-contract problems:\n")
        assertTrue(summary, problems.isEmpty())
    }
}
