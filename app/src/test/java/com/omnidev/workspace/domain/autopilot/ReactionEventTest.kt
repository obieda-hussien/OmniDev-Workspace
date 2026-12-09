package com.omnidev.workspace.domain.autopilot

import com.omnidev.workspace.domain.taskstate.FinishRecord
import com.omnidev.workspace.domain.taskstate.InMemoryTaskStateStore
import com.omnidev.workspace.domain.taskstate.NewTask
import com.omnidev.workspace.domain.taskstate.TaskStatus
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReactionEventTest {
    private val ownerChatId = 101L
    private val ownerUserId = 101L

    private fun reactionUpdate(
        updateId: Long = 500L,
        chatId: Long = ownerChatId,
        chatType: String = "private",
        userId: Long = ownerUserId,
        isBot: Boolean = false,
        messageId: Long = 42L,
        date: Long = 1_700_000_000L,
        oldReactionJson: String = """[{"type":"emoji","emoji":"👍"}]""",
        newReactionJson: String = """[{"type":"emoji","emoji":"❤️"}]"""
    ) = JSONObject(
        """{
            "update_id": $updateId,
            "message_reaction": {
                "chat": {"id": $chatId, "type": "$chatType"},
                "message_id": $messageId,
                "user": {"id": $userId, "is_bot": $isBot},
                "date": $date,
                "old_reaction": $oldReactionJson,
                "new_reaction": $newReactionJson
            }
        }"""
    )

    @Test fun parserAcceptsOwnerReaction() {
        val parsed = ReactionEvent.parse(reactionUpdate(), ownerChatId, ownerUserId)
        assertNotNull(parsed)
        parsed!!
        assertEquals(500L, parsed.updateId)
        assertEquals(ownerChatId, parsed.chatId)
        assertEquals(42L, parsed.messageId)
        assertEquals(ownerUserId, parsed.userId)
        assertEquals("❤️", parsed.emoji)
        assertEquals("👍", parsed.oldEmoji)
        assertEquals(1_700_000_000L, parsed.date)
        assertEquals("telegram-reaction:500", parsed.eventKey)

        val added = ReactionEvent.parse(
            reactionUpdate(
                updateId = 501L,
                oldReactionJson = "[]",
                newReactionJson = """[{"type":"emoji","emoji":"🔥"}]"""
            ),
            ownerChatId,
            ownerUserId
        )
        assertNotNull(added)
        assertEquals("🔥", added!!.emoji)
        assertNull(added.oldEmoji)

        val stacked = ReactionEvent.parse(
            reactionUpdate(
                updateId = 502L,
                oldReactionJson = """[{"type":"emoji","emoji":"👍"}]""",
                newReactionJson = """[{"type":"emoji","emoji":"👍"},{"type":"emoji","emoji":"🎉"}]"""
            ),
            ownerChatId,
            ownerUserId
        )
        assertNotNull(stacked)
        assertEquals("🎉", stacked!!.emoji)
        assertEquals("👍", stacked.oldEmoji)
    }

    @Test fun parserRejectsForeignUser() {
        assertNull(ReactionEvent.parse(reactionUpdate(userId = 999L), ownerChatId, ownerUserId))
        assertNull(ReactionEvent.parse(reactionUpdate(isBot = true), ownerChatId, ownerUserId))

        val anonymous = reactionUpdate().apply {
            getJSONObject("message_reaction").remove("user")
            getJSONObject("message_reaction").put("actor_chat", JSONObject().put("id", ownerChatId))
        }
        assertNull(ReactionEvent.parse(anonymous, ownerChatId, ownerUserId))
    }

    @Test fun parserRejectsForeignChat() {
        assertNull(ReactionEvent.parse(reactionUpdate(chatId = 999L), ownerChatId, ownerUserId))
        assertNull(ReactionEvent.parse(reactionUpdate(chatType = "group"), ownerChatId, ownerUserId))
    }

    @Test fun parserRejectsBlankEmoji() {
        assertNull(ReactionEvent.parse(reactionUpdate(newReactionJson = "[]"), ownerChatId, ownerUserId))
        assertNull(
            ReactionEvent.parse(
                reactionUpdate(newReactionJson = """[{"type":"emoji","emoji":""}]"""),
                ownerChatId,
                ownerUserId
            )
        )
        assertNull(
            ReactionEvent.parse(
                reactionUpdate(newReactionJson = """[{"type":"emoji","emoji":"   "}]"""),
                ownerChatId,
                ownerUserId
            )
        )
        assertNull(
            ReactionEvent.parse(
                reactionUpdate(newReactionJson = """[{"type":"custom_emoji","custom_emoji_id":"123"}]"""),
                ownerChatId,
                ownerUserId
            )
        )
    }

    @Test fun recordingSameReactionTwiceYieldsOneEvent() = runBlocking {
        val store = InMemoryTaskStateStore()
        val sessionId = 7L
        val taskId = "tg-task-1"
        assertTrue(store.createTask(NewTask(taskId, sessionId, "Check deployment status", createdAt = 1_000L)))
        assertTrue(store.transitionTask(taskId, TaskStatus.RUNNING, "started", 1_001L, "start-$taskId").ok)

        val event = ReactionEvent.parse(reactionUpdate(updateId = 888L), ownerChatId, ownerUserId)!!

        assertTrue(ReactionEvent.recordForActiveTask(store, sessionId, event))
        assertTrue(store.eventRecorded(taskId, event.eventKey))

        assertFalse(ReactionEvent.recordForActiveTask(store, sessionId, event))
        val matchingEvents = store.events(taskId, 100, 0).filter { it.eventKey == event.eventKey }
        assertEquals(1, matchingEvents.size)
        assertEquals(ReactionEvent.ENTITY_TYPE, matchingEvents.single().entityType)
        assertEquals("42", matchingEvents.single().entityId)
        assertEquals("👍", matchingEvents.single().from)
        assertEquals("❤️", matchingEvents.single().to)
        assertEquals(1_700_000_000_000L, matchingEvents.single().at)
        assertEquals(TaskStatus.RUNNING, store.task(taskId)!!.status)
    }

    @Test fun recordingWithNoActiveTaskDoesNothing() = runBlocking {
        val store = InMemoryTaskStateStore()
        val sessionId = 19L
        val event = ReactionEvent.parse(reactionUpdate(updateId = 889L), ownerChatId, ownerUserId)!!

        assertFalse(ReactionEvent.recordForActiveTask(store, sessionId, event))

        val completedTaskId = "tg-task-done"
        assertTrue(store.createTask(NewTask(completedTaskId, sessionId, "Finished task", createdAt = 1_000L)))
        assertTrue(store.transitionTask(completedTaskId, TaskStatus.RUNNING, "started", 1_001L, "start-$completedTaskId").ok)
        assertTrue(
            store.finalizeTask(
                completedTaskId,
                TaskStatus.COMPLETED,
                FinishRecord("completed", "done", "digest"),
                emptyList(),
                1_002L,
                "finish-$completedTaskId"
            ).ok
        )

        assertFalse(ReactionEvent.recordForActiveTask(store, sessionId, event))
        assertFalse(store.eventRecorded(completedTaskId, event.eventKey))
        assertEquals(TaskStatus.COMPLETED, store.task(completedTaskId)!!.status)
    }
}
