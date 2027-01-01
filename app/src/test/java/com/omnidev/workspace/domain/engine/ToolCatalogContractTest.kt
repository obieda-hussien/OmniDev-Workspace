package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The tool catalog's own contract, read from the declarations.
 *
 * A tool that takes an action has to say which actions it takes, and a parameter that only some
 * actions need has to name them. When the declaration says one thing and the runtime does another,
 * the disagreement is resolved silently: the model fills the schema it was given and the run acts on
 * a shape nobody meant. That is how a search became a play.
 *
 * The tools below are the ones that take an action and declare none. The list is pinned **by name**
 * and every entry carries the reason it is there - one exempt by decision, one conversion work not yet
 * done - so a tool can neither join it nor leave it silently: converting one means removing it here
 * with its actions declared, and a new tool that takes an action without declaring them fails
 * immediately. When the list is empty this test is the strict rule on its own.
 *
 * It reads the declarations rather than an assembled catalog, because the tool manager needs a
 * `Context` and a database. A declaration whose values come from a constant is still counted as
 * declaring its actions, but the second rule skips it: this test does not guess at values it cannot
 * read.
 */
class ToolCatalogContractTest {
    private data class Declaration(
        val name: String,
        val source: String,
        val takesAction: Boolean,
        val declaresActions: Boolean,
        /** The declared actions, or empty when they come from a constant this scan cannot read. */
        val actions: List<String>,
        val requiredForActions: Map<String, List<String>>
    )

    private val roots = listOf("src/main/java", "src/advanced/java", "src/team/java", "src/pro/java")
        .map(::File).filter { it.isDirectory }

    private val declarations: List<Declaration> by lazy { read() }

    @Test
    fun `the catalog was actually read`() {
        assertTrue(
            "No source roots under ${File(".").absolutePath}; this test assumes the module directory is the working directory",
            roots.isNotEmpty()
        )
        assertTrue("Only ${declarations.size} tool declarations were found", declarations.size > 25)
    }

    @Test
    fun `tools that take an action without declaring their actions are the pinned list`() {
        val unguarded = declarations
            .filter { it.takesAction && !it.declaresActions }
            .map { it.name }
            .distinct()
            .sorted()
        assertEquals(
            "A tool joined or left the list of tools that take an action without declaring it. PINNED holds the " +
                "tools that were seen doing this on purpose: declare the actions with allowedValues and remove the " +
                "entry, or add one with the reason it is exempt beside it.",
            PINNED.sorted().toString(),
            unguarded.toString()
        )
    }

    @Test
    fun `every action-specific parameter names an action the tool declares`() {
        val problems = mutableListOf<String>()
        for (declaration in declarations) {
            val actions = declaration.actions
            if (actions.isEmpty()) continue
            for ((parameter, needed) in declaration.requiredForActions) {
                for (action in needed) {
                    if (action !in actions) problems +=
                        "${declaration.source}: ${declaration.name}.$parameter is required for '$action', " +
                            "which is not one of $actions"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun read(): List<Declaration> {
        val found = mutableListOf<Declaration>()
        for (root in roots) {
            root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
                val text = file.readText()
                for (block in blocks(text, "ToolDefinition(")) {
                    val name = Regex("""name\s*=\s*"([a-z0-9_]+)"""").find(block)?.groupValues?.get(1)
                        ?: continue
                    val parameters = blocks(block, "ToolParameter(")
                    val action = parameters.firstOrNull { parameterName(it) == "action" }
                    found += Declaration(
                        name = name,
                        source = file.name,
                        takesAction = action != null,
                        declaresActions = action?.contains("allowedValues") == true,
                        actions = action?.let { strings(it, "allowedValues") }.orEmpty(),
                        requiredForActions = parameters.mapNotNull { parameter ->
                            val parameterName = parameterName(parameter) ?: return@mapNotNull null
                            val needed = strings(parameter, "requiredForActions")
                            if (needed.isEmpty()) null else parameterName to needed
                        }.toMap()
                    )
                }
            }
        }
        return found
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

    /**
     * The parameter's name, wherever it is written: the quoted first argument, or a `name = "..."` named argument
     * in any position. Reading only the positional form made a declaration in the named-argument form invisible,
     * so a tool could take an action, declare none, and never appear in the pinned list at all; reading only a
     * leading `name =` would leave the same hole for a call that writes its named arguments in another order.
     */
    private fun parameterName(parameter: String): String? =
        Regex("""^\s*\(\s*"([A-Za-z_]+)"""").find(parameter)?.groupValues?.get(1)
            ?: Regex("""\bname\s*=\s*"([A-Za-z_]+)"""").find(parameter)?.groupValues?.get(1)

    /**
     * The string values of a `listOf(...)` assigned to [key], or empty when they are not written out:
     * a constant (`= ACTIONS`) or a list a constant is appended to (`listOf(...) + mutations`) cannot
     * be read here, and this test does not guess.
     */
    private fun strings(parameter: String, key: String): List<String> {
        val assignment = parameter.indexOf("$key =")
        if (assignment < 0) return emptyList()
        val rest = parameter.substring(assignment)
        val list = rest.indexOf("listOf(")
        if (list < 0) return emptyList()
        val fromList = rest.substring(list)
        val block = blocks(fromList, "listOf(").firstOrNull() ?: return emptyList()
        // `listOf(...) + mutations` writes out only part of the values, so the whole set is unknown.
        val afterBlock = fromList.substring(fromList.indexOf("listOf(") + "listOf(".length - 1 + block.length)
        if (afterBlock.trimStart().startsWith("+")) return emptyList()
        return Regex(""""([^"]+)"""").findAll(block).map { it.groupValues[1] }.toList()
    }

    private companion object {
        /**
         * Tools that take an action and declare none. Each entry says why it is exempt, so the list is a
         * record of decisions rather than a queue of work someone forgot.
         */
        val PINNED = listOf(
            // #711 keeps this one as it is: it takes a free-form action and the decision to convert it is open.
            "enhanced_intent_resolver",
            // Retired, and that is why it is not conversion work: nothing registers this definition or dispatches
            // through its switch any more, and RoutineRunner migrates routine steps off the name. It stays pinned
            // rather than converted, because declaring actions for a tool no call can reach would only look like
            // coverage. Deleting the dead definition is a decision of its own.
            "termux_bridge"
        )
    }
}
