package com.omnidev.workspace.data.tools

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TasksReadPolicyTest {
    @Test fun onlyReadOperationsAndExactAccountAndTitleAreAccepted() {
        assertEquals(TasksReadPolicy.Selection("owner@example.com", null),
            TasksReadPolicy.selection(mapOf("action" to "list_lists", "account" to "OWNER@example.com")))
        val read = mapOf("action" to "list_tasks", "account" to "owner@example.com", "list_title" to "Work")
        assertEquals(TasksReadPolicy.Selection("owner@example.com", "Work"), TasksReadPolicy.selection(read))
        assertNull(TasksReadPolicy.selection(read + ("list_id" to "untrusted")))
        assertNull(TasksReadPolicy.selection(read - "list_title"))
        assertNull(TasksReadPolicy.selection(read + ("action" to "insert")))
    }

    @Test fun namedListRequiresUnambiguousExactMatchAndNeverExposesProviderId() {
        val item = JSONObject().put("id", "trusted_abcd").put("title", "Work")
        val lists = JSONObject().put("items", JSONArray().put(item))
        assertEquals("trusted_abcd", TasksReadPolicy.listId(lists, "Work"))
        assertNull(TasksReadPolicy.listId(lists, "work"))
        assertFalse(TasksReadPolicy.renderLists(lists).contains("trusted_abcd"))
        lists.put("nextPageToken", "untrusted_next")
        assertNull(TasksReadPolicy.listId(lists, "Work"))
        lists.remove("nextPageToken")
        lists.optJSONArray("items")!!.put(item)
        assertNull(TasksReadPolicy.listId(lists, "Work"))
    }

    @Test fun networkRequestIsFixedAndReturnsOnlyLimitedIncompleteMetadata() {
        val lists = TasksReadPolicy.listsUrl().toHttpUrl()
        val tasks = TasksReadPolicy.tasksUrl("trusted_abcd").toHttpUrl()
        assertEquals("tasks.googleapis.com", lists.host)
        assertEquals("/tasks/v1/users/@me/lists", lists.encodedPath)
        assertEquals("/tasks/v1/lists/trusted_abcd/tasks", tasks.encodedPath)
        assertEquals("false", tasks.queryParameter("showCompleted"))
        assertEquals("20", tasks.queryParameter("maxResults"))
        assertThrows(IllegalArgumentException::class.java) { TasksReadPolicy.tasksUrl("../users") }
        val raw = JSONObject().put("items", JSONArray()
            .put(JSONObject().put("title", "Plan").put("status", "needsAction")
                .put("due", "2026-12-04T00:00:00.000Z").put("notes", "Private note"))
            .put(JSONObject().put("title", "Hide completed").put("status", "completed")))
            .put("nextPageToken", "untrusted_next")
        val rendering = TasksReadPolicy.renderTasks(raw)
        assertTrue(rendering.contains("\"due_date\":\"2026-12-04\""))
        assertFalse(rendering.contains("Private note"))
        assertFalse(rendering.contains("Hide completed"))
        assertFalse(rendering.contains("untrusted_next"))
    }
}
