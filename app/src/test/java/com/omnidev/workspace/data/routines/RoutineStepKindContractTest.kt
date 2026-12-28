package com.omnidev.workspace.data.routines

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What every [RoutineStepKind] becomes when a saved routine runs.
 *
 * `RoutineRunner` turns a step into a `semantic_ui` call by string arithmetic - `"routine_"` plus
 * the kind's lowercased name - for every kind it does not handle itself. The action that produces
 * has to be one `semantic_ui` declares, or the tool refuses a call the runner just built, and the
 * refusal surfaces as a routine that stops with "unsupported action" on a step the user taught
 * correctly.
 *
 * That is a silent disagreement waiting to happen: adding a kind to the enum, or renaming one,
 * changes the action string with nothing to notice it. This test notices. Every kind is pinned to
 * what it becomes, a new kind fails until it is declared here, and every action this table produces
 * must appear in `semantic_ui`'s own declaration.
 *
 * The declaration is read from source rather than from the assembled tool, because the tool needs a
 * `Context` and lives in a flavor source set.
 */
class RoutineStepKindContractTest {

    /** How the runner handles a kind: the action it sends to `semantic_ui`, or why it sends none. */
    private enum class Handling { SEMANTIC_UI, TOOL, PAUSES }

    private data class Rule(val handling: Handling, val action: String? = null)

    private val rules: Map<RoutineStepKind, Rule> = mapOf(
        // The `when` in RoutineRunner's else-branch: "routine_" + kind.name.lowercase().
        RoutineStepKind.CLICK to Rule(Handling.SEMANTIC_UI, "routine_click"),
        RoutineStepKind.LONG_CLICK to Rule(Handling.SEMANTIC_UI, "routine_long_click"),
        RoutineStepKind.TYPE to Rule(Handling.SEMANTIC_UI, "routine_type"),
        RoutineStepKind.SCROLL to Rule(Handling.SEMANTIC_UI, "routine_scroll"),
        // Handled before that branch: its own literal action, and the two that never reach a tool.
        RoutineStepKind.WAIT to Rule(Handling.SEMANTIC_UI, "routine_wait"),
        RoutineStepKind.TOOL to Rule(Handling.TOOL),
        RoutineStepKind.DECISION to Rule(Handling.PAUSES),
        RoutineStepKind.USER to Rule(Handling.PAUSES)
    )

    private val semanticUi = listOf(
        "src/main/java", "src/advanced/java", "src/team/java", "src/pro/java"
    ).map(::File).filter { it.isDirectory }
        .flatMap { root -> root.walkTopDown().filter { it.name == "SemanticUITool.kt" }.toList() }
        .firstOrNull()

    @Test
    fun `every routine step kind is accounted for`() {
        assertEquals(
            "A kind was added to or removed from RoutineStepKind. Decide what the runner sends for it, " +
                "add it to this table, and make sure semantic_ui declares that action.",
            RoutineStepKind.values().map { it.name }.sorted().toString(),
            rules.keys.map { it.name }.sorted().toString()
        )
    }

    @Test
    fun `a kind handled by semantic_ui names an action`() {
        val missing = rules.filterValues { it.handling == Handling.SEMANTIC_UI && it.action.isNullOrBlank() }
        assertTrue("These kinds send an action to semantic_ui but name none: ${missing.keys}", missing.isEmpty())
    }

    @Test
    fun `the actions this table produces are declared by semantic_ui`() {
        val file = semanticUi ?: throw AssertionError(
            "SemanticUITool.kt was not found under ${File(".").absolutePath}; this test assumes the module directory is the working directory"
        )
        val declared = declaredActions(file.readText())
        assertTrue("No action parameter with allowedValues was read from ${file.name}", declared.isNotEmpty())
        val produced = rules.values.mapNotNull { it.action }.distinct()
        val undeclared = produced.filter { it !in declared }
        assertTrue(
            "RoutineRunner sends actions semantic_ui does not declare, so the tool will refuse the call " +
                "the runner builds: $undeclared. Declared: ${declared.sorted()}",
            undeclared.isEmpty()
        )
    }

    @Test
    fun `the runner's own action literals are in this table`() {
        val runner = listOf("src/main/java").map(::File)
            .flatMap { root -> root.walkTopDown().filter { it.name == "RoutineRunner.kt" }.toList() }
            .firstOrNull() ?: throw AssertionError("RoutineRunner.kt was not found")
        val literals = Regex(""""routine_[a-z_]+"""").findAll(runner.readText())
            .map { it.value.trim('"') }.distinct().toList()
        val produced = rules.values.mapNotNull { it.action }.toSet()
        val unpinned = literals.filter { it !in produced }
        assertTrue(
            "RoutineRunner writes these actions literally, and this table does not account for them: " +
                "$unpinned. The table is what pins the routine_ surface, so add them there.",
            unpinned.isEmpty()
        )
    }

    /** The `action` parameter's `allowedValues`, read from the declaration with its parentheses balanced. */
    private fun declaredActions(source: String): List<String> {
        val parameter = blocks(source, "ToolParameter(")
            .firstOrNull { Regex("""^\s*\(\s*"action"""").containsMatchIn(it) }
            ?: return emptyList()
        val at = parameter.indexOf("allowedValues")
        if (at < 0) return emptyList()
        val list = blocks(parameter.substring(at), "listOf(").firstOrNull() ?: return emptyList()
        return Regex(""""([^"]+)"""").findAll(list).map { it.groupValues[1] }.toList()
    }

    /** The argument list of every `marker(` in [text], with its own parentheses balanced. */
    private fun blocks(text: String, marker: String): List<String> {
        val found = mutableListOf<String>()
        var from = 0
        while (true) {
            val at = text.indexOf(marker, from)
            if (at < 0) return found
            val open = at + marker.length - 1
            var depth = 0
            var i = open
            while (i < text.length) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) break
                    }
                }
                i++
            }
            found += text.substring(open, minOf(i + 1, text.length))
            from = i + 1
        }
    }
}
