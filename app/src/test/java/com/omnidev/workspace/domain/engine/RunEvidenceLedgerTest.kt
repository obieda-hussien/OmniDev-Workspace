package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.domain.engine.completion.FinishRequest
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import com.omnidev.workspace.domain.engine.completion.FinishVerifier
import com.omnidev.workspace.domain.engine.completion.VerificationContext
import org.junit.Assert.*
import org.junit.Test

class RunEvidenceLedgerTest {
    private fun record(ledger: RunEvidenceLedger, id: String, tool: String, args: Map<String, String>, output: String, error: Boolean = false) =
        ledger.record(ToolCall(id, tool, args), ToolCallResult(id, tool, output, error))

    @Test fun `runtime outcome headers do not promote empty or no matches observations to success`() {
        val l = RunEvidenceLedger("empty")
        for ((index, body) in listOf("", "(no output)", "NO_MATCHES: Nothing found").withIndex()) {
            val r = com.omnidev.workspace.data.tools.ToolExecutionSemantics.normalize("find_files",
                com.omnidev.workspace.data.tools.ToolExecutionResult(body))
            record(l, "$index", "find_files", emptyMap(), r.output)
        }
        assertTrue(l.snapshot().all { it.outcome == RunEvidenceLedger.Outcome.EMPTY })
        assertFalse(com.omnidev.workspace.domain.engine.completion.FinishVerifier.evaluate(
            com.omnidev.workspace.domain.engine.completion.VerificationContext("empty", null, l.snapshot(), true),
            com.omnidev.workspace.domain.engine.completion.FinishRequest(com.omnidev.workspace.domain.engine.completion.FinishStatus.COMPLETED, "Found source files")).accepted)
    }
    @Test fun `empty find output is recorded as EMPTY not success`() {
        val ledger = RunEvidenceLedger()
        record(ledger, "1", "find_files", mapOf("directory" to "/a", "name_pattern" to "*.kt"), "(no output)")
        val text = ledger.render()
        assertTrue(text.startsWith("[RUN LEDGER"))
        assertTrue(text.contains("find_files") && text.contains("EMPTY"))
        assertTrue(ledger.groundingNote("done").contains("find_files:empty"))
    }

    @Test fun `weak whatsapp calls include the refusal evidence`() {
        val ledger = RunEvidenceLedger()
        val refusal = "The Cloud API is not configured, so only the built-in fallback is left, and it can only send a message. Action 'get_profile' is unavailable through that fallback. Open WhatsApp with app_manager_tool for screen automation."
        record(ledger, "whatsapp", "whatsapp", mapOf("action" to "get_profile"), refusal, error = true)

        val note = ledger.groundingNote("done")
        assertTrue(note.contains("whatsapp:error×1"))
        // The ledger keeps 140 characters of a tool's own sentence, and the summary prints exactly that.
        assertTrue(note.contains(refusal.take(140)))
    }

    @Test fun `file names never returned by a tool are flagged`() {
        val ledger = RunEvidenceLedger()
        record(ledger, "1", "agent_runtime", mapOf("action" to "file_list"), "MainActivity.kt\nREADME.md")
        val flagged = ledger.unverifiedReferences("Read MainActivity.kt and Theme.kt in /app/src/Color.kt")
        assertEquals(listOf("/app/src/Color.kt", "Theme.kt"), flagged)
    }

    @Test fun `code fences and unverified user supplied names are handled correctly`() {
        val ledger = RunEvidenceLedger()
        val answer = "See `Foo.kt`:\n```kotlin\nimport Bar.kt\n```"
        assertEquals(listOf("Foo.kt"), ledger.unverifiedReferences(answer))
        assertEquals(
            listOf("Foo.kt"),
            ledger.unverifiedReferences(
                answer,
                extraEvidence = listOf(ToolCallResult("failed", "read_file", "please open Foo.kt", true))
            )
        )
        assertTrue(
            ledger.unverifiedReferences(
                answer,
                extraEvidence = listOf(ToolCallResult("prior", "read_file", "File: Foo.kt\ncontents", false))
            ).isEmpty()
        )

        val verified = RunEvidenceLedger()
        record(verified, "2", "read_file", mapOf("path" to "/workspace/Foo.kt"), "File: Foo.kt\ncontents")
        assertTrue(verified.unverifiedReferences(answer).isEmpty())
    }

    @Test fun `successful read paths survive corpus eviction`() {
        val ledger = RunEvidenceLedger()
        record(ledger, "first", "read_file", mapOf("path" to "/workspace/early/Foo.kt"), "early file contents")
        repeat(8) { index ->
            record(ledger, "large-$index", "list_files", emptyMap(), "x".repeat(65_000))
        }

        assertEquals("", ledger.groundingNote("Read /workspace/early/Foo.kt and Foo.kt"))
        assertEquals(
            listOf("/different/dir/Foo.kt", "/early/Foo.kt"),
            ledger.unverifiedReferences("Read /different/dir/Foo.kt and /early/Foo.kt")
        )
    }

    @Test fun `absolute path evidence does not validate a different directory with the same filename`() {
        val ledger = RunEvidenceLedger()
        record(
            ledger,
            "path",
            "read_file",
            mapOf("path" to "/workspace/Foo.kt"),
            "Read file /workspace/Foo.kt successfully"
        )
        assertEquals(
            listOf("/another/folder/Foo.kt"),
            ledger.unverifiedReferences("Read /another/folder/Foo.kt")
        )
        assertTrue(ledger.unverifiedReferences("Read /workspace/Foo.kt").isEmpty())
    }

    @Test fun `absolute path does not match a longer filename prefix`() {
        val ledger = RunEvidenceLedger()
        record(
            ledger,
            "suffix",
            "read_file",
            mapOf("path" to "/workspace/Foo.kt.backup"),
            "Read file /workspace/Foo.kt.backup"
        )
        assertEquals(
            listOf("/workspace/Foo.kt"),
            ledger.unverifiedReferences("Read /workspace/Foo.kt")
        )
    }

    @Test fun `a later successful call recovers an earlier transient failure`() {
        val ledger = RunEvidenceLedger()
        record(ledger, "failed", "agent_runtime", mapOf("action" to "shell_script"), "SHIZUKU_UNAVAILABLE", error = true)
        record(ledger, "probe", "agent_runtime", mapOf("action" to "env_probe"), "Fresh probe")
        record(ledger, "retry", "agent_runtime", mapOf("action" to "shell_script"), "Completed")
        assertTrue(ledger.groundingNote("Execution completed").isEmpty())
    }

    @Test fun `native retry recovers a repaired shell call without losing correction provenance`() {
        val ledger = RunEvidenceLedger("alias-run")
        val args = mapOf("action" to "shell_script", "script" to "git --version")
        val origin = "action=shell, parameter=command"
        val corrected = ToolCall("failed", "agent_runtime", args).copy(correctionOrigin = origin)
        ledger.record(corrected, ToolCallResult("failed", "agent_runtime", "Transient failure", true))
        assertEquals(1, FinishVerifier.openErrors(ledger.snapshot()).size)
        record(ledger, "retry", "agent_runtime", args, "git version 2.45")
        val evidence = ledger.snapshot()
        assertEquals(evidence[0].target, evidence[1].target)
        assertTrue(FinishVerifier.openErrors(evidence).isEmpty())
        assertTrue(ledger.groundingNote("Execution completed").isEmpty())
        assertTrue(ledger.render().contains(origin))
        assertTrue(ledger.renderCitable().contains(origin))
        assertFalse(evidence[0].target.contains(origin))
    }

    @Test fun `successful read of another path leaves the failed resource unresolved`() {
        val ledger = RunEvidenceLedger("local-run", null)
        val path = mapOf("path" to "/workspace/First report.md")
        record(ledger, "failed", "read_file", path, "Permission denied", error = true)
        record(ledger, "other", "read_file", mapOf("path" to "/workspace/First draft.md"), "Other report")

        fun accepted() = FinishVerifier.evaluate(
            VerificationContext("local-run", null, ledger.snapshot(), true),
            FinishRequest(FinishStatus.COMPLETED, "Read the report")
        ).accepted
        assertFalse(accepted())
        assertTrue(ledger.groundingNote("Read the report").contains("read_file:error"))

        record(ledger, "recovered", "read_file", path, "Requested report contents")
        assertTrue(accepted())
        assertTrue(ledger.groundingNote("Read the report").isEmpty())
    }

    @Test fun `foreign worker readback cannot verify a local edit`() {
        val local = RunEvidenceLedger("local-run", "worker")
        val foreign = RunEvidenceLedger("local-run", "other-worker")
        val path = mapOf("path" to "/workspace/report.md")
        record(local, "edit", "patch_file_content", path, "Report updated")
        record(foreign, "foreign-read", "read_file", path, "Updated report")
        val evidence = local.snapshot() + foreign.snapshot().map { it.copy(seq = 2) }

        val report = FinishVerifier.evaluate(
            VerificationContext("local-run", "worker", evidence, true),
            FinishRequest(FinishStatus.COMPLETED, "Updated and verified the report")
        )
        assertFalse(report.accepted)
        assertFalse(report.results.single { it.criterion.id == "R3" }.met)
    }

    @Test fun `actions skipped after steering are not reported as execution failures`() {
        val ledger = RunEvidenceLedger()
        record(ledger, "skip", "write_file", mapOf("path" to "/workspace/obsolete.kt"),
            "Skipped: the user redirected this run before this action started.", error = true)
        assertTrue(ledger.groundingNote("Kept the requested file").isEmpty())
        assertTrue(ledger.render().contains("SKIPPED"))
    }

    @Test fun `tool arguments do not prove a file was returned`() {
        val ledger = RunEvidenceLedger()
        record(ledger, "3", "read_file", mapOf("path" to "/workspace/Secret.kt"),
            "File not found: /workspace/Secret.kt; permission denied", error = true)
        assertEquals(listOf("Secret.kt"), ledger.unverifiedReferences("Successfully read Secret.kt"))
    }

    @Test fun `ledger omits raw command and URL arguments that may contain secrets`() {
        val ledger = RunEvidenceLedger()
        record(
            ledger,
            "secret",
            "http_request",
            mapOf(
                "action" to "get",
                "path" to "/workspace/Foo.kt",
                "url" to "https://example.com?token=TOPSECRET_VALUE",
                "command" to "curl -H 'Authorization: Bearer VERY_SECRET_BEARER'"
            ),
            "ok"
        )
        val rendered = ledger.render()
        assertTrue(rendered.contains("path=/workspace/Foo.kt"))
        assertFalse(rendered.contains("TOPSECRET_VALUE"))
        assertFalse(rendered.contains("VERY_SECRET_BEARER"))
        assertFalse(rendered.contains("url="))
        assertFalse(rendered.contains("command="))
    }

    @Test fun `ledger keeps problems and drops old successes into counts`() {
        val ledger = RunEvidenceLedger()
        repeat(60) { record(ledger, "$it", "read_file", mapOf("path" to "/f$it"), "ok $it") }
        record(ledger, "e", "git_manager", mapOf("action" to "push"), "denied", error = true)
        val text = ledger.render(maxOk = 5)
        assertTrue(text.contains("read_file×55"))
        assertTrue(text.contains("git_manager") && text.contains("ERROR"))
        assertFalse(text.contains("/f0 "))
    }
}
