package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.autopilot.WakeScope
import com.omnidev.workspace.data.autopilot.WakeScopeGate
import com.omnidev.workspace.data.ipc.ExternalEffectGrant
import com.omnidev.workspace.data.ipc.ExternalEffectGuard
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RestrictedFileDispatchTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun wakeFileBackendDeletesOnlyTheOneBoundFile() = runBlocking {
        val dir = folder.root.canonicalFile
        val bound = File(dir, "archive_report.txt").apply { writeText("fixture") }
        val other = File(dir, "report_archive.txt").apply { writeText("fixture") }
        val gate = WakeScopeGate(WakeScope.of("delete \"${bound.path}\"")) {}
        val backend = FileToolManager().apply { restrictedDeleteCheck = gate::authorizeDelete }
        assertTrue(delete(backend, other, dir).isError)
        assertTrue(other.exists())
        assertFalse(delete(backend, bound, dir).isError)
        assertFalse(bound.exists())
    }

    @Test fun sameGatewayFileBackendUsesCurrentGrantEveryTime() = runBlocking {
        val dir = folder.root.canonicalFile
        val file = File(dir, "report.txt").apply { writeText("fixture") }
        val caller = "com.example.connected"
        val grant = ExternalEffectGrant(caller, requireNotNull(DeleteFileEffect.named(file.path)))
        var grants = listOf(grant)
        val gate = ExternalEffectGuard(caller, "Example", { grants }, {})
        val backend = FileToolManager().apply { restrictedDeleteCheck = gate::authorizeDelete }
        assertFalse(delete(backend, file, dir).isError)
        assertFalse(file.exists())
        file.writeText("another fixture")
        grants = emptyList()
        assertTrue(delete(backend, file, dir).isError)
        assertTrue(file.isFile)
    }

    private suspend fun delete(backend: FileToolManager, file: File, dir: File) =
        backend.executeTool("delete_file", mapOf("filePath" to file.path), dir.path)
}
