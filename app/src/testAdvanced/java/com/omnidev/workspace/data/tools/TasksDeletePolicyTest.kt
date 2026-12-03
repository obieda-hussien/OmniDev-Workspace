package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.auth.TasksAccess
import com.omnidev.workspace.data.auth.TasksPermission
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TasksDeletePolicyTest {
    private val raw = mapOf("action" to "delete_task", "account" to "owner@example.com",
        "list_id" to "myList", "task_id" to "oneTask")
    private val target get() = requireNotNull(TasksDeletePolicy.target(raw))
    private fun task() = JSONObject().put("id", "oneTask").put("title", "Fixture")
        .put("etag", "\"v1\"").put("status", "needsAction")

    @Test fun separateGrantAndExactlyOnePath() {
        assertEquals(TasksPermission.WRITE.scope, TasksPermission.DELETE.scope)
        assertNotEquals(TasksPermission.WRITE.filename, TasksPermission.DELETE.filename)
        assertNotEquals(TasksPermission.READ.filename, TasksPermission.DELETE.filename)
        assertNull(TasksDeletePolicy.target(raw + ("task_id" to "*")))
        assertNull(TasksDeletePolicy.target(raw + ("list_id" to "@default")))
        assertNull(TasksDeletePolicy.target(raw + ("bulk" to "true")))
        assertEquals("/tasks/v1/lists/myList/tasks/oneTask", TasksDeletePolicy.deleteUrl(target).encodedPath)
        assertNull(TasksDeletePolicy.deleteUrl(target).query)
    }

    @Test fun blocksAssigningLinksChildrenAndUnknownMetadata() {
        assertNotNull(TasksDeletePolicy.eligibleTask(task(), "oneTask"))
        assertNull(TasksDeletePolicy.eligibleTask(task().put("assignmentInfo", JSONObject()), "oneTask"))
        assertNull(TasksDeletePolicy.eligibleTask(task().put("links", JSONArray().put(JSONObject())), "oneTask"))
        assertNull(TasksDeletePolicy.eligibleTask(task().put("parent", "someParent"), "oneTask"))
        assertNull(TasksDeletePolicy.eligibleTask(task().put("id", "wrong"), "oneTask"))
        assertNull(TasksDeletePolicy.eligibleTask(task().put("etag", ""), "oneTask"))
        assertFalse(TasksDeletePolicy.childrenPageSafe(JSONObject().put("items",
            JSONArray().put(JSONObject().put("id", "child").put("parent", "oneTask"))), "oneTask"))
        assertTrue(TasksDeletePolicy.childrenPageSafe(JSONObject().put("items",
            JSONArray().put(JSONObject().put("id", "item").put("parent", "otherTask"))), "oneTask"))
        assertFalse(TasksDeletePolicy.childrenPageSafe(JSONObject().put("items",
            JSONArray().put(JSONObject().put("parent", "otherTask"))), "oneTask"))
    }

    @Test fun receiptRequiresEmptySuccessAndExactAbsence() {
        assertTrue(TasksDeletePolicy.emptySuccess(204, 0))
        assertTrue(TasksDeletePolicy.emptySuccess(200, 0))
        assertFalse(TasksDeletePolicy.emptySuccess(202, 0))
        assertFalse(TasksDeletePolicy.emptySuccess(204, 1))
        assertFalse(TasksDeletePolicy.emptySuccess(404, 0))
        assertTrue(TasksDeletePolicy.tombstone(JSONObject().put("id", "oneTask").put("deleted", true), "oneTask"))
        assertFalse(TasksDeletePolicy.tombstone(JSONObject().put("id", "otherTask").put("deleted", true), "oneTask"))
    }

    @Test fun approvalMustBeInteractiveAndExact() = runBlocking {
        val preview = TasksAccess.DeletePreview("Fixture list", requireNotNull(TasksDeletePolicy.eligibleTask(task(), "oneTask")), "gr")
        var calls = 0
        val remove: suspend (TasksDeletePolicy.Target, TasksAccess.DeletePreview) -> Unit = { _, _ -> calls++ }
        assertEquals("USER_ACTION_REQUIRED", TasksTool.reviewedDelete(target, null, { preview }, remove).classification)
        val denied = ConfirmationGate { kind, text, _ ->
            assertEquals(ConfirmationKind.CONNECTED_APP_ACTION, kind)
            assertTrue(text.contains("Permanently delete") && text.contains("Fixture list") && text.contains("oneTask"))
            false
        }
        assertEquals("USER_ACTION_REQUIRED", TasksTool.reviewedDelete(target, denied, { preview }, remove).classification)
        val masked = preview.copy(listTitle = "password=never_show")
        assertTrue(TasksTool.reviewedDelete(target, ConfirmationGate { _, _, _ -> error("must not show") },
            { masked }, remove).isError)
        assertEquals(0, calls)
    }

    @Test fun unknownDeleteIsNotRetried() = runBlocking {
        val preview = TasksAccess.DeletePreview("Fixture list", requireNotNull(TasksDeletePolicy.eligibleTask(task(), "oneTask")), "gr")
        var calls = 0
        val outcome = TasksTool.reviewedDelete(target, ConfirmationGate { _, _, _ -> true }, { preview }) { _, _ ->
            calls++
            throw java.io.IOException("synthetic timeout")
        }
        assertEquals(1, calls)
        assertEquals("GOOGLE_TASKS_DELETE_OUTCOME_UNKNOWN", outcome.classification)
        assertFalse(outcome.retryable)
    }
}
