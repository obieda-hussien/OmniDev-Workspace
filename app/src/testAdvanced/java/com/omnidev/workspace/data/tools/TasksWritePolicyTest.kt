package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.data.auth.TasksAccess
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class TasksWritePolicyTest {
    private val create = mapOf("action" to "create_task", "account" to "user@example.com",
        "list_id" to "exampleList", "title" to "Local fixture")
    private val complete = (create - "title") + mapOf("action" to "complete_task", "task_id" to "exampleTask")
    @Test fun usesExactValidatedTargetsAndRejectsExtraArguments() {
        assertNotNull(TasksWritePolicy.mutation(create))
        assertNull(TasksWritePolicy.mutation(create + ("list_id" to "@default")))
        assertNull(TasksWritePolicy.mutation(create + ("list_id" to "x/../../y")))
        assertNull(TasksWritePolicy.mutation(create + ("extra" to "true")))
        assertNull(TasksWritePolicy.mutation(create + ("title" to "x\ny")))
        assertNotNull(TasksWritePolicy.mutation(complete))
    }
    @Test fun verifiesTaskReplyExactlyAndRequiresFreshPrivateTarget() {
        val operation = requireNotNull(TasksWritePolicy.mutation(complete))
        val task = JSONObject().put("id", "exampleTask").put("title", "Fixture").put("status", "needsAction")
            .put("etag", "\"fixture\"")
        assertNotNull(TasksWritePolicy.pendingTask(task, "exampleTask"))
        assertNull(TasksWritePolicy.pendingTask(JSONObject(task.toString()).put("assignmentInfo", JSONObject()), "exampleTask"))
        assertNull(TasksWritePolicy.pendingTask(JSONObject(task.toString()).put("deleted", true), "exampleTask"))
        val done = task.put("status", "completed").put("completed", "2026-12-03T08:00:00Z")
        assertEquals("exampleTask", TasksWritePolicy.receipt(operation, done))
        assertNull(TasksWritePolicy.receipt(operation, done.put("id", "otherTask")))
    }
    @Test fun missingAndDeniedApprovalNeverDispatch() = runBlocking {
        val mutation = requireNotNull(TasksWritePolicy.mutation(create))
        var previews = 0
        var writes = 0
        val preview: suspend (TasksWritePolicy.Mutation) -> TasksAccess.Preview = {
            previews++; TasksAccess.Preview("Fixture list", null, "generation")
        }
        val write: suspend (TasksWritePolicy.Mutation, TasksAccess.Preview) -> String = { _, _ ->
            writes++; "exampleTask"
        }
        assertEquals("USER_ACTION_REQUIRED", TasksTool.reviewedChange(mutation, null, preview, write).classification)
        assertEquals(0, previews)
        val deny = ConfirmationGate { _, summary, _ ->
            assertTrue(summary.contains("exampleList") && summary.contains("Local fixture"))
            false
        }
        assertEquals("USER_ACTION_REQUIRED", TasksTool.reviewedChange(mutation, deny, preview, write).classification)
        assertEquals(0, writes)
    }

    @Test fun unknownWriteAttemptsOnlyOnce() = runBlocking {
        val mutation = requireNotNull(TasksWritePolicy.mutation(create))
        var attempts = 0
        val result = TasksTool.reviewedChange(mutation, ConfirmationGate { _, _, _ -> true },
            { TasksAccess.Preview("Fixture list", null, "generation") }) { _, _ ->
            attempts++
            throw IOException("synthetic timeout")
        }
        assertEquals(1, attempts)
        assertEquals("GOOGLE_TASKS_OUTCOME_UNKNOWN", result.classification)
        assertFalse(result.retryable)
    }
}
