package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.autopilot.ReplyGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutopilotWakeRunTest {
    private val whatsapp = "com.whatsapp"
    private val instruction = "reply to any WhatsApp message"
    private val armed = AutopilotControlState(enabled = true, armedTaskPrompt = "Review the notification")
    private val nowMs = 1_700_000_000_000L

    @Test fun disabledWithArmedTaskAndInstruction() {
        val state = armed.copy(enabled = false, instruction = instruction)
        assertEquals(WakeRunPlan.NotEnabled, AutopilotWakeRun.plan(state, whatsapp, null, nowMs))
    }

    @Test fun enabledWithoutArmedTask() {
        val state = AutopilotControlState(enabled = true)
        assertEquals(WakeRunPlan.NoArmedTask, AutopilotWakeRun.plan(state, whatsapp, null, nowMs))
    }

    @Test fun enabledWithBlankArmedPrompt() {
        val state = armed.copy(armedTaskPrompt = " \t\n")
        assertEquals(WakeRunPlan.NoArmedTask, AutopilotWakeRun.plan(state, whatsapp, null, nowMs))
    }

    @Test fun armedWithoutReplyInstruction() {
        val plan = AutopilotWakeRun.plan(armed, whatsapp, null, nowMs) as WakeRunPlan.Start
        assertEquals(armed.armedTaskPrompt, plan.taskPrompt)
        assertEquals(Decision.NoInstruction, plan.replyDecision)
    }

    @Test fun whatsAppInstructionCoversWhatsApp() {
        val state = armed.copy(instruction = instruction)
        val plan = AutopilotWakeRun.plan(state, whatsapp, null, nowMs) as WakeRunPlan.Start
        assertEquals(Decision.Allowed, plan.replyDecision)
    }

    @Test fun whatsAppInstructionDoesNotCoverTelegram() {
        val state = armed.copy(instruction = instruction)
        val plan = AutopilotWakeRun.plan(state, "org.telegram.messenger", null, nowMs) as WakeRunPlan.Start
        assertEquals(Decision.NotCovered, plan.replyDecision)
    }

    @Test fun eventLineNamesTheConversationThatWokeTheRun() {
        val conversationLabel = "Riley"
        val plan = AutopilotWakeRun.plan(armed, whatsapp, conversationLabel, nowMs) as WakeRunPlan.Start
        assertEquals("New notification from com.whatsapp, conversation \"Riley\"", plan.eventLine)
    }

    @Test fun eventLineStaysPlainWhenTheNotificationNamedNoOne() {
        val plan = AutopilotWakeRun.plan(armed, whatsapp, null, nowMs) as WakeRunPlan.Start
        assertEquals("New notification from com.whatsapp", plan.eventLine)
    }

    @Test fun eventLineCarriesTheSenderOnlyWhenItDiffersFromTheConversation() {
        assertEquals(
            "New notification from com.whatsapp, conversation \"Design team\", from Riley",
            AutopilotWakeRun.eventLine(whatsapp, "Design team", "Riley")
        )
        assertEquals(
            "New notification from com.whatsapp, conversation \"Riley\"",
            AutopilotWakeRun.eventLine(whatsapp, "Riley", "Riley")
        )
    }

    @Test fun runRecordedTenSecondsAgoIsTooSoon() {
        val state = armed.copy(lastRunAtMs = nowMs - 10_000L)
        assertEquals(WakeRunPlan.TooSoon, AutopilotWakeRun.plan(state, whatsapp, null, nowMs))
    }

    @Test fun runRecordedFiveMinutesAgoStarts() {
        val state = armed.copy(lastRunAtMs = nowMs - 300_000L)
        assertTrue(AutopilotWakeRun.plan(state, whatsapp, null, nowMs) is WakeRunPlan.Start)
    }

    @Test fun lastRunInTheFutureIsTooSoon() {
        val state = armed.copy(lastRunAtMs = nowMs + 10_000L)
        assertEquals(WakeRunPlan.TooSoon, AutopilotWakeRun.plan(state, whatsapp, null, nowMs))
    }

    @Test fun replyDecisionDisabledWithInstructionReturnsNull() {
        val state = armed.copy(enabled = false, instruction = instruction)
        assertNull(AutopilotWakeRun.replyDecision(state, whatsapp, null, "Hello"))
    }

    @Test fun replyDecisionEnabledWithBlankTextReturnsNull() {
        val state = armed.copy(instruction = instruction)
        assertNull(AutopilotWakeRun.replyDecision(state, whatsapp, null, " \t\n"))
    }

    @Test fun replyDecisionAllowsWhatsAppForWhatsAppInstruction() {
        val state = armed.copy(instruction = instruction)
        assertEquals(Decision.Allowed, AutopilotWakeRun.replyDecision(state, whatsapp, null, "Hello"))
    }

    @Test fun replyDecisionDoesNotCoverTelegramForWhatsAppInstruction() {
        val state = armed.copy(instruction = instruction)
        assertEquals(Decision.NotCovered, AutopilotWakeRun.replyDecision(state, "org.telegram.messenger", null, "Hello"))
    }

    @Test fun replyDecisionWithNullInstructionReturnsNoInstruction() {
        val state = armed.copy(instruction = null)
        assertEquals(Decision.NoInstruction, AutopilotWakeRun.replyDecision(state, whatsapp, null, "Hello"))
    }

    @Test fun aGrantForOneContactMatchesOnlyThatContact() {
        val state = armed.copy(instruction = "reply to Riley")
        assertEquals(Decision.Allowed, AutopilotWakeRun.replyDecision(state, whatsapp, "Riley", "Hello"))
        assertEquals(Decision.NotCovered, AutopilotWakeRun.replyDecision(state, whatsapp, "Sam", "Hello"))
        // Without a label the contact grant cannot be matched, and the app-wide grant does not exist.
        assertEquals(Decision.NotCovered, AutopilotWakeRun.replyDecision(state, whatsapp, null, "Hello"))
    }

    @Test fun anAppWideGrantStillCoversEveryContact() {
        val state = armed.copy(instruction = instruction)
        assertEquals(Decision.Allowed, AutopilotWakeRun.replyDecision(state, whatsapp, "Riley", "Hello"))
    }
}
