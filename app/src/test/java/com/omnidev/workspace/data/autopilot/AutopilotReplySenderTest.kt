package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutopilotReplySenderTest {
    @Test
    fun oneQualifyingActionReturnsItsIndex() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = false, sameProfile = true, standardAction = true, freeFormFields = 1),
            ReplyActionMeta(creatorMatches = true, sameProfile = true, standardAction = true, freeFormFields = 1),
        )

        assertEquals(1, AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun creatorMismatchReturnsNull() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = false, sameProfile = true, standardAction = true, freeFormFields = 1),
        )

        assertNull(AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun wrongProfileReturnsNull() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = true, sameProfile = false, standardAction = true, freeFormFields = 1),
        )

        assertNull(AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun contextualActionReturnsNull() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = true, sameProfile = true, standardAction = false, freeFormFields = 1),
        )

        assertNull(AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun authenticationRequiredActionReturnsNull() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = true, sameProfile = true, standardAction = false, freeFormFields = 1),
        )

        assertNull(AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun twoFreeFormFieldsReturnsNull() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = true, sameProfile = true, standardAction = true, freeFormFields = 2),
        )

        assertNull(AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun twoQualifyingActionsReturnsNull() {
        val actions = listOf(
            ReplyActionMeta(creatorMatches = true, sameProfile = true, standardAction = true, freeFormFields = 1),
            ReplyActionMeta(creatorMatches = true, sameProfile = true, standardAction = true, freeFormFields = 1),
        )

        assertNull(AutopilotReplySender.chooseReplyAction(actions))
    }

    @Test
    fun emptyListReturnsNull() {
        assertNull(AutopilotReplySender.chooseReplyAction(emptyList()))
    }
}
