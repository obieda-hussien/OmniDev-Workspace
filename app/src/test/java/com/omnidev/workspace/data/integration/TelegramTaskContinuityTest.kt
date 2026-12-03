package com.omnidev.workspace.data.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramTaskContinuityTest {
    private val owner = TelegramTaskContinuity.Session("bot-a", 101)
    private val history = TelegramTaskContinuity(2)
    private val objective = "ابدء بقي شوف ملفاتك و طور نفسك Omni dev workspace\n\nبسرعه"

    @Test fun egyptianContinueKeepsExactObjectiveAfterUrgencyAndChatter() {
        assertFalse(history.resolve(owner, objective)!!.verifyFirst)
        history.resolve(owner, "بسرعه")
        history.resolve(owner, "لييييي")
        history.resolve(owner, "تبا\n\nلي كدن")
        val continuation = history.resolve(owner, "طب كمّل بقي؟")!!
        assertEquals(objective, continuation.objective)
        assertTrue(continuation.verifyFirst)
        assertEquals(objective, history.resolve(owner, "كمل بقي")!!.objective)
    }

    @Test fun bareContinueWithNoAnchorDoesNotStartAVagueTask() {
        assertNull(history.resolve(owner, "كمل بقي"))
        assertNull(history.resolve(owner, "please continue!"))
    }

    @Test fun explicitNewInstructionsReplaceTheAnchorRatherThanResumeIt() {
        history.resolve(owner, objective)
        val explicit = "Continue with a different repo and inspect its tests"
        val request = history.resolve(owner, explicit)!!
        assertEquals(explicit, request.objective)
        assertFalse(request.verifyFirst)
        assertEquals(explicit, history.resolve(owner, "continue")!!.objective)
    }

    @Test fun clearAndBotOrChatChangeDoNotCarryTheObjective() {
        history.resolve(owner, objective)
        assertNull(history.resolve(owner.copy(botFingerprint = "bot-b"), "continue"))
        assertNull(history.resolve(owner.copy(chatId = 102), "continue"))
        history.clear(owner)
        assertNull(history.resolve(owner, "continue"))
    }

    @Test fun recoveryTracksTheCorrectOwnerMessageWithoutReplacingItsTrigger() {
        history.resolve(owner, objective, 41)
        assertTrue(TelegramTaskContinuity.isContinuation("طب كمّل بقي؟"))
        assertTrue(history.resolve(owner, "كمّل", 42)!!.verifyFirst)
        assertEquals(41L, history.lastTrigger(owner))
        history.resolve(owner, "Open YouTube", 43)
        assertEquals(43L, history.lastTrigger(owner))
        history.clear(owner)
        assertNull(history.lastTrigger(owner))
    }

    @Test fun oldestEntriesAreEvicted() {
        history.resolve(owner, objective)
        history.resolve(owner.copy(chatId = 102), "Open project A")
        history.resolve(owner.copy(chatId = 103), "Open project B")
        assertNull(history.resolve(owner, "continue"))
    }
}
