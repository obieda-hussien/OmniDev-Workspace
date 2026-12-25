package com.omnidev.workspace.ci

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A value exported to `$GITHUB_ENV` is set for the next step, not the current one. Reading it back in the
 * same step under `set -u` aborts that step.
 *
 * That is how the first versioned Admin build never reached Telegram while every required check stayed
 * green: the badging check printed `versionCode=2507 versionName=1.0.2507-admin`, then the step died on
 * `ADMIN_VERSION_LABEL: unbound variable`, and the two delivery steps after it were skipped. The artifact
 * was built correctly and never left CI.
 */
class WorkflowEnvScopeTest {
    /** `echo "NAME=$value" >> "$GITHUB_ENV"` */
    private val export = Regex("""echo\s+"([A-Z][A-Z0-9_]*)=[^"]*"\s*>>\s*"${'$'}GITHUB_ENV"""")

    /** `${NAME}` */
    private val use = Regex("""\${'$'}\{([A-Z][A-Z0-9_]*)\}""")

    @Test fun `a step never reads back a value it exports for later steps`() {
        val problems = ArrayList<String>()
        stepBodies(workflow().readText()).forEachIndexed { index, body ->
            val exported = export.findAll(body).map { it.groupValues[1] }.toSet()
            if (exported.isEmpty()) return@forEachIndexed
            use.findAll(body).map { it.groupValues[1] }.filter { it in exported }.distinct()
                .forEach { problems += "step ${index + 1} exports $it to GITHUB_ENV and reads it back in the same step" }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** One entry per workflow step, from its list marker to the next one. Enough structure without a YAML parser. */
    private fun stepBodies(workflow: String): List<String> =
        workflow.split(Regex("""(?m)^\s*-\s+(?:name|uses):"""))

    private fun workflow(): File {
        val relative = ".github/workflows/android-ci.yml"
        val found = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, relative) }
            .firstOrNull { it.isFile }
        assertTrue("$relative not found from ${File("").absolutePath}; this test must read the real workflow", found != null)
        return found!!
    }
}
