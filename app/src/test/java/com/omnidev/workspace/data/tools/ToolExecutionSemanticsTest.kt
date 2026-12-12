package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolExecutionSemanticsTest {

    @Test
    fun `security exception hidden behind final echo becomes error`() {
        val raw = ToolExecutionResult(
            output = """
                SUCCESS
                [stderr]
                Exception occurred while executing 'put':
                java.lang.SecurityException: Permission Denial: getCurrentUser() requires android.permission.INTERACT_ACROSS_USERS
            """.trimIndent()
        )

        val result = ToolExecutionSemantics.normalize("agent_runtime", raw)

        assertTrue(result.isError)
        assertEquals("ANDROID_PERMISSION_DENIED", result.classification)
        assertTrue(result.persistentFailure)
        assertTrue(result.output.startsWith("[omni-outcome] status=FAIL"))
    }

    @Test
    fun `typed nonzero status overrides successful wrapper and stale header`() {
        val raw = ToolExecutionResult(
            "[omni-outcome] status=PASS class=SUCCESS\npartial output",
            classification = "SUCCESS",
            exitCode = 13,
            backend = "shizuku-user-service",
            verification = "wrapper finished"
        )

        val result = ToolExecutionSemantics.normalize("hex_dump", raw)

        assertTrue(result.isError)
        assertEquals("NON_ZERO_EXIT", result.classification)
        assertEquals(13, result.exitCode)
        assertEquals(null, result.verification)
        assertTrue(result.output.startsWith("[omni-outcome] status=FAIL"))
        assertEquals("partial output", ToolExecutionSemantics.observationBody(result.output))
    }

    @Test
    fun `structured grep no matches stays successful across normalization`() {
        val raw = ToolExecutionResult("NO_MATCHES: empty search", classification = "NO_MATCHES",
            exitCode = 1, backend = "termux")

        val first = ToolExecutionSemantics.normalize("agent_runtime", raw)
        val second = ToolExecutionSemantics.normalize("agent_runtime", first)

        assertFalse(second.isError)
        assertEquals(1, second.exitCode)
        assertEquals("NO_MATCHES", second.classification)
    }

    @Test
    fun `old crash log on stdout is data not current command failure`() {
        val raw = ToolExecutionResult(
            output = """
                2026-09-16 archived.log
                java.lang.SecurityException: Permission Denial: historical crash only
                stack trace follows here
            """.trimIndent()
        )

        val result = ToolExecutionSemantics.normalize("agent_runtime", raw)

        assertFalse(result.isError)
        assertEquals("SUCCESS", result.classification)
        assertTrue(result.output.startsWith("[omni-outcome] status=PASS"))
    }

    @Test
    fun `nonzero exit marker cannot be reported success`() {
        val raw = ToolExecutionResult(
            output = "❌ terminal failed (exit=1) [Termux err=-1]\nNo su program found on this device"
        )

        val result = ToolExecutionSemantics.normalize("agent_runtime", raw)

        assertTrue(result.isError)
        assertEquals(1, result.exitCode)
        assertEquals("ROOT_UNAVAILABLE", result.classification)
    }

    @Test
    fun `rish native loader failure is persistent when tool already reports error`() {
        val raw = ToolExecutionResult(
            output = "java.lang.UnsatisfiedLinkError: couldn't find \"librish.so\"",
            isError = true
        )

        val result = ToolExecutionSemantics.normalize("privileged_tool", raw)

        assertTrue(result.isError)
        assertEquals("RISH_NATIVE_LOADER_FAILURE", result.classification)
        assertTrue(ToolExecutionSemantics.isPersistentFailure(result))
    }

    @Test
    fun `typed zero exit survives old process status recorded on stdout`() {
        val raw = ToolExecutionResult(
            output = "previous build: test worker exited (exit=13)",
            backend = "shizuku-user-service",
            exitCode = 0
        )

        val result = ToolExecutionSemantics.normalize("run_terminal", raw)

        assertFalse(result.isError)
        assertEquals(0, result.exitCode)
        assertEquals("SUCCESS", result.classification)
        assertEquals(raw.output, ToolExecutionSemantics.observationBody(result.output))
    }

    @Test
    fun `legacy exit headers still work when the producer has no typed code`() {
        val result = ToolExecutionSemantics.normalize("run_terminal", ToolExecutionResult("[exit_code: 7]"))

        assertTrue(result.isError)
        assertEquals(7, result.exitCode)
    }

    @Test
    fun `normal terminal output stays successful`() {
        val result = ToolExecutionSemantics.normalize(
            "agent_runtime",
            ToolExecutionResult("Python 3.14.6")
        )

        assertFalse(result.isError)
        assertEquals("SUCCESS", result.classification)
    }

    @Test
    fun `large observations are compacted while telemetry survives`() {
        val result = ToolExecutionSemantics.normalize(
            "agent_runtime",
            ToolExecutionResult("x".repeat(20_000))
        )

        assertTrue(result.truncated)
        assertTrue(result.output.length < 5_000)
        assertTrue(result.output.startsWith("[omni-outcome]"))
        assertTrue(result.output.contains("observation compacted"))
    }
    @Test
    fun `run terminal exit zero with security exception is still failure`() {
        val raw = ToolExecutionResult(
            output = """
                $ content query --uri content://sms
                [exit_code: 0]
                [stdout]
                (empty)
                [stderr]
                Error while accessing provider:sms
                java.lang.SecurityException: Permission Denial: requires android.permission.ACCESS_CONTENT_PROVIDERS_EXTERNALLY
            """.trimIndent(),
            exitCode = 0,
            backend = "app-shell"
        )

        val result = ToolExecutionSemantics.normalize("run_terminal", raw)

        assertTrue(result.isError)
        assertEquals("ANDROID_PERMISSION_DENIED", result.classification)
        assertEquals("app-shell", result.backend)
        assertTrue(result.persistentFailure)
    }

    @Test
    fun `unsupported Android shell argument is not reported as success`() {
        val raw = ToolExecutionResult(
            output = """
                usage: adb shell content query --uri <URI>
                [ERROR] Unsupported argument: --limit
            """.trimIndent()
        )

        val result = ToolExecutionSemantics.normalize("shizuku_command", raw)

        assertTrue(result.isError)
        assertEquals("UNSUPPORTED_ARGUMENT", result.classification)
    }

    @Test
    fun `Termux RunCommand transport failure gets stable persistent class`() {
        val raw = ToolExecutionResult(
            output = "[termux] Android could not resolve/start Termux RunCommandService.",
            isError = true
        )

        val result = ToolExecutionSemantics.normalize("agent_runtime", raw)

        assertTrue(result.isError)
        assertEquals("TERMUX_RUN_COMMAND_UNAVAILABLE", result.classification)
        assertTrue(ToolExecutionSemantics.isPersistentFailure(result))
    }


    @Test
    fun `degraded diagnostics remain successful when one backend warning is embedded`() {
        val raw = ToolExecutionResult(
            output = """
                Overall       : DEGRADED_BUT_USABLE
                Preferred now : shizuku-user-service
                Termux smoke  : [termux] Android could not resolve/start Termux RunCommandService
                Shizuku       : PASS uid=2000(shell)
            """.trimIndent(),
            isError = false,
            classification = "DEGRADED_BUT_USABLE",
            backend = "shizuku-user-service",
            verification = "functional backend=shizuku-user-service"
        )

        val result = ToolExecutionSemantics.normalize("execution_diagnostics", raw)

        assertFalse(result.isError)
        assertEquals("DEGRADED_BUT_USABLE", result.classification)
        assertTrue(result.output.startsWith("[omni-outcome] status=PASS"))
    }


    @Test
    fun `confirmed process failure cannot inherit transport retry from its output`() {
        val raw = ToolExecutionResult(
            output = "old log: Shizuku request timeout",
            isError = true,
            classification = "NON_ZERO_EXIT",
            exitCode = 13,
            backend = "shizuku-user-service"
        )

        val result = ToolExecutionSemantics.normalize("privileged_tool", raw)

        assertTrue(result.isError)
        assertEquals(13, result.exitCode)
        assertEquals("NON_ZERO_EXIT", result.classification)
        assertFalse(result.retryable)
    }

    @Test
    fun `confirmed process failure cannot inherit a persistent permission block from output`() {
        val raw = ToolExecutionResult(
            output = "old log: java.lang.SecurityException: Permission Denial: historical crash only",
            isError = true,
            classification = "NON_ZERO_EXIT",
            exitCode = 2,
            backend = "shizuku-user-service"
        )

        val result = ToolExecutionSemantics.normalize("privileged_tool", raw)

        assertFalse(ToolExecutionSemantics.isPersistentFailure(result))
    }

    @Test
    fun `pending user approval is a persistent non-retryable outcome`() {
        val raw = ToolExecutionResult(
            output =
                "USER_ACTION_REQUIRED: Requested runtime permission READ_SMS. Android is waiting for user approval.",
            isError = true
        )

        val result = ToolExecutionSemantics.normalize("request_permission", raw)

        assertTrue(result.isError)
        assertEquals("USER_ACTION_REQUIRED", result.classification)
        assertTrue(ToolExecutionSemantics.isPersistentFailure(result))
        assertFalse(result.retryable)
    }

    @Test
    fun `termux wait timeout is transient and not an external-apps block`() {
        val raw = ToolExecutionResult(
            output = "terminal failed [Termux err=1]\n[termux] Timed out waiting for Termux result after 120000ms\n" +
                "Termux setup: install official Termux, grant com.termux.permission.RUN_COMMAND to OmniDev, then set " +
                "allow-external-apps=true in ~/.termux/termux.properties and restart Termux.",
            isError = true
        )

        val result = ToolExecutionSemantics.normalize("agent_runtime", raw)

        assertTrue(result.isError)
        assertEquals("TERMUX_RESULT_TIMEOUT", result.classification)
        assertTrue(result.retryable)
        assertFalse(result.persistentFailure)
    }

    @Test
    fun `explicit external-apps refusal stays a persistent block`() {
        val raw = ToolExecutionResult(
            output = "Termux refused the command: set allow-external-apps=true in ~/.termux/termux.properties",
            isError = true
        )

        val result = ToolExecutionSemantics.normalize("agent_runtime", raw)

        assertEquals("TERMUX_EXTERNAL_APPS_DISABLED", result.classification)
        assertTrue(result.persistentFailure)
    }

    @Test
    fun `bad gateway is a transient failure that can be retried`() {
        val raw = ToolExecutionResult(
            output = "socialmediavideo.searchyoutube failed: HTTP 502 Bad Gateway",
            isError = true
        )

        val result = ToolExecutionSemantics.normalize("socialmediavideo.searchyoutube", raw, retrySafe = false)

        assertTrue(result.isError)
        assertEquals(ToolExecutionSemantics.TRANSIENT_CLASSIFICATION, result.classification)
        assertTrue(result.retryable)
        assertFalse(result.persistentFailure)
    }

    @Test
    fun `rate limit and gateway timeout are transient`() {
        listOf(
            "Request failed with status code 429",
            "Error: 503 Service Unavailable",
            "upstream timed out while reading the HTTP response",
        ).forEach { text ->
            val result = ToolExecutionSemantics.normalize("web_search", ToolExecutionResult(text, true))
            assertEquals(text, ToolExecutionSemantics.TRANSIENT_CLASSIFICATION, result.classification)
            assertTrue(text, result.retryable)
            assertFalse(text, result.persistentFailure)
        }
    }

    @Test
    fun `a transient status never makes a mutation retryable`() {
        val raw = ToolExecutionResult(
            output = "HTTP 502 from the server",
            isError = true,
            classification = "MUTATION_OUTCOME_UNKNOWN"
        )

        val result = ToolExecutionSemantics.normalize("create_file", raw, retrySafe = false)

        assertEquals("MUTATION_OUTCOME_UNKNOWN", result.classification)
        assertFalse(result.retryable)
    }
}
