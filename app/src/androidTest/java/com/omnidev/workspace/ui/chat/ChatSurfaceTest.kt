package com.omnidev.workspace.ui.chat

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.ui.theme.OmniDevTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.omnidev.workspace.data.db.entities.ChatSessionEntity
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.R
import com.omnidev.workspace.domain.engine.OmniMode
import com.omnidev.workspace.domain.engine.RunEnding
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatSurfaceTest {
    @get:Rule val compose = createComposeRule()

    private fun modeOption(title: String) = compose.onNode(hasText(title) and
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

    @Test fun modePickerPreservesTheChosenModeAndOffersOnlyAvailableModes() {
        val mode = mutableStateOf(OmniMode.CHAT)
        compose.setContent { MaterialTheme { ModeSelector(mode.value, { mode.value = it }) } }
        compose.onNodeWithContentDescription("Choose conversation mode").performClick()
        if (!OmniMode.permitted(OmniMode.AGENT)) {
            modeOption("Agent").assertDoesNotExist()
            modeOption("Multi-agent").assertDoesNotExist()
            modeOption("Chat").assertDoesNotExist()
            compose.onNodeWithText("Chat").assertIsDisplayed()
            compose.onAllNodes(isDialog()).assertCountEquals(0)
            compose.runOnIdle { assertEquals(OmniMode.CHAT, mode.value) }
            return
        }
        modeOption("Agent").performClick()
        compose.runOnIdle { assertEquals(OmniMode.AGENT, mode.value) }
        compose.onNodeWithContentDescription("Choose conversation mode").performClick()
        modeOption("Agent").assertIsSelected()
        if (!OmniMode.permitted(OmniMode.SWARM)) {
            modeOption("Multi-agent").assertDoesNotExist()
            modeOption("Chat").performClick()
            return
        }
        modeOption("Multi-agent").performClick()
        compose.runOnIdle { assertEquals(OmniMode.SWARM, mode.value) }
        compose.onNodeWithContentDescription("Choose conversation mode").performClick()
        modeOption("Chat").performClick()
        compose.runOnIdle { assertEquals(OmniMode.CHAT, mode.value) }
    }

    @Test fun collapsedMessageCopiesItsFullContentAndRepliesToItsStableIdentity() {
        val message = ChatMessage(role = MessageRole.USER, content = "رسالة عربية English " + "a".repeat(520), messageId = "original")
        var reply: ChatMessage? = null
        compose.setContent { MaterialTheme { MessageBubble(message, onReply = { reply = it }) } }
        compose.onNodeWithText("Read full message").assertExists()
        compose.onNodeWithContentDescription("Copy message").performClick()
        compose.onNodeWithContentDescription("Reply to message").performClick()
        compose.runOnIdle {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(message.content, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertEquals(message.messageId, reply?.messageId)
        }
        compose.onNodeWithText("Read full message").performClick()
        compose.onNodeWithText(message.content).assertExists()
    }

    @Test fun lastMessageEditorCancelsWithoutChangingTheMessageAndRejectsBlankSave() {
        val message = ChatMessage(MessageRole.USER, "original", userInput = "original")
        var saved: String? = null
        compose.setContent { MaterialTheme { MessageBubble(message, onEdit = { saved = it }) } }
        compose.onNodeWithContentDescription("Edit last message").performClick()
        compose.onNodeWithTag("last-message-text").performTextReplacement("edited")
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(null, saved) }
        compose.onNodeWithContentDescription("Edit last message").performClick()
        compose.onNodeWithTag("last-message-text").assertTextContains("original")
        compose.onNodeWithTag("last-message-text").performTextReplacement(" ")
        compose.onNodeWithTag("save-regenerate").assertIsNotEnabled()
        compose.onNodeWithTag("last-message-text").performTextReplacement("الرسالة الجديدة")
        compose.onNodeWithTag("save-regenerate").performClick()
        compose.runOnIdle { assertEquals("الرسالة الجديدة", saved) }
    }

    @Test fun processingDisablesRegenerationAndEditing() {
        compose.setContent { MaterialTheme { Column {
            MessageBubble(ChatMessage(MessageRole.ASSISTANT, "answer"), onRegenerate = {}, actionsEnabled = false)
            MessageBubble(ChatMessage(MessageRole.USER, "question"), onEdit = {}, actionsEnabled = false)
        } } }
        compose.onNodeWithContentDescription("Regenerate last response").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Edit last message").assertIsNotEnabled()
    }

    @Test fun composerPreventsEmptySendAndKeepsStopAvailableDuringProcessing() {
        val text = mutableStateOf("")
        val processing = mutableStateOf(false)
        var sends = 0
        var stops = 0
        compose.setContent { MaterialTheme {
            ChatInputBar(text.value, { text.value = it }, { sends++; text.value = "" }, { stops++ }, processing.value)
        } }
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("اختبار")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.runOnIdle { assertEquals(1, sends); processing.value = true }
        compose.onNodeWithContentDescription("Message Omni").assertIsEnabled().performTextInput("المهمة التالية")
        compose.onNodeWithContentDescription("Stop agent").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops); assertEquals(1, sends); assertEquals("المهمة التالية", text.value) }
    }

    @Test fun liveFollowUpSendsWithoutStoppingAndKeepsIndependentStopControl() {
        val text = mutableStateOf("")
        var followUps = 0
        var stops = 0
        compose.setContent { MaterialTheme {
            ChatInputBar(text.value, { text.value = it }, { followUps++; text.value = "" }, { stops++ },
                isProcessing = true, allowSteering = true)
        } }
        compose.onNodeWithContentDescription("Send follow-up").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Stop agent").assertIsEnabled()
        compose.onNodeWithContentDescription("Message Omni").performTextInput("استنى، استخدم Kotlin")
        compose.onNodeWithContentDescription("Send follow-up").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, followUps); assertEquals(0, stops) }
        compose.onNodeWithContentDescription("Stop agent").performClick()
        compose.runOnIdle { assertEquals(1, stops); assertEquals(1, followUps) }
    }

    @Test fun bulkDeletionRequiresConfirmationAndPassesOnlySelectedSessionIds() {
        val sessions = listOf(ChatSessionEntity(id = 11, title = "Pinned project", isPinned = true),
            ChatSessionEntity(id = 22, title = "Another project"))
        var deleted: Set<Long>? = null
        compose.setContent { MaterialTheme {
            ChatHistoryDrawer(sessions, 11, {}, {}, {}, { _, _ -> }, {}, {}, { deleted = it }, {})
        } }
        compose.onNodeWithText("Pinned project").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Delete selected conversations").performClick()
        compose.runOnIdle { assertEquals(null, deleted) }
        compose.onNodeWithText("Delete").performClick()
        compose.runOnIdle { assertEquals(setOf(11L), deleted) }
        compose.onNodeWithText("Another project").assertExists()
    }

    @Test fun historySourceFiltersAndSearchDoNotMixUnrelatedConversations() {
        val sessions = listOf(ChatSessionEntity(id = 11, title = "App project", isPinned = true),
            ChatSessionEntity(id = 22, title = "Telegram task", source = ChatSessionEntity.SOURCE_TELEGRAM))
        compose.setContent { MaterialTheme {
            ChatHistoryDrawer(sessions, null, {}, {}, {}, { _, _ -> }, {}, {}, {}, {})
        } }
        compose.onNodeWithText("Sources").performClick()
        compose.onNodeWithText("Telegram").performClick()
        compose.onNodeWithText("Telegram task").assertExists()
        compose.onNodeWithText("App project").assertDoesNotExist()
        compose.onNodeWithText("All").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("project")
        compose.onNodeWithText("App project").assertExists()
        compose.onNodeWithText("Telegram task").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Telegram task").assertExists()
    }
    @Test fun drawerKeepsOneSettingsAndBrowserEntryWithSavedConversationActions() {
        val sessions = listOf(ChatSessionEntity(id = 1, title = "Design notes", isPinned = true),
            ChatSessionEntity(id = 2, title = "Code review"))
        compose.setContent { OmniDevTheme(darkTheme = false, dynamicColor = false) {
            Box(Modifier.width(320.dp).testTag("conversation-drawer")) {
                ChatHistoryDrawer(sessions, 1, {}, {}, {}, { _, _ -> }, {}, {}, {}, {})
            }
        } }
        compose.onAllNodesWithText("Settings").assertCountEquals(1)
        compose.onAllNodesWithText("Browser").assertCountEquals(1)
        compose.onNodeWithText("Design notes").assertIsDisplayed()
        saveChatPreview(compose, "conversation-drawer", "drawer-light.png")
    }

    @Test fun historyRowShowsTheRunEndingBesideACleanTitle() {
        val stopped = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.session_run_status_stopped)
        val sessions = listOf(ChatSessionEntity(id = 31, title = "Fix Gradle tests", runStatus = RunEnding.INTERRUPTED))
        compose.setContent { MaterialTheme { ChatHistoryDrawer(sessions, 31, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}) } }
        // The title is exactly the title: the ending lives in the metadata line, not in the name.
        compose.onNodeWithText("Fix Gradle tests").assertIsDisplayed()
        compose.onAllNodesWithText(stopped, substring = true).assertCountEquals(1)
    }

    @Test fun conversationWithoutARunEndingGrowsNoStatusLabel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sessions = listOf(ChatSessionEntity(id = 32, title = "Just chatting"))
        compose.setContent { MaterialTheme { ChatHistoryDrawer(sessions, 32, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}) } }
        compose.onNodeWithText("Just chatting").assertIsDisplayed()
        listOf(R.string.session_run_status_completed, R.string.session_run_status_stopped, R.string.session_run_status_failed)
            .forEach { compose.onAllNodesWithText(context.getString(it), substring = true).assertCountEquals(0) }
    }

    @Test fun historySearchStillFindsAConversationByItsRunEnding() {
        val completed = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.session_run_status_completed)
        val sessions = listOf(ChatSessionEntity(id = 33, title = "Refactor build", runStatus = RunEnding.COMPLETED),
            ChatSessionEntity(id = 34, title = "Something else"))
        compose.setContent { MaterialTheme { ChatHistoryDrawer(sessions, null, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}) } }
        compose.onNode(hasSetTextAction()).performTextInput(completed)
        compose.onNodeWithText("Refactor build").assertExists()
        compose.onNodeWithText("Something else").assertDoesNotExist()
    }

    @Test fun threadHeaderShowsTheRunEndingWithoutJoiningItToTheTitle() {
        val completed = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.session_run_status_completed)
        compose.setContent { MaterialTheme {
            ModeSelector(OmniMode.CHAT, {}, conversationTitle = "Fix Gradle tests", conversationStatus = completed)
        } }
        compose.onNodeWithText("Fix Gradle tests").assertIsDisplayed()
        compose.onNodeWithText(completed).assertIsDisplayed()
    }

    @Test fun drawerHidesTheStaleEndingOfTheConversationThatIsRunning() {
        val completed = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.session_run_status_completed)
        val sessions = listOf(ChatSessionEntity(id = 51, title = "Running now", runStatus = RunEnding.COMPLETED),
            ChatSessionEntity(id = 52, title = "Finished earlier", runStatus = RunEnding.COMPLETED))
        compose.setContent { MaterialTheme {
            ChatHistoryDrawer(sessions, 51, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, isOpen = true, isProcessing = true)
        } }
        compose.onNodeWithText("Running now").assertIsDisplayed()
        // Only the conversation that is not running still shows its stored ending.
        compose.onAllNodesWithText(completed, substring = true).assertCountEquals(1)
    }

    @Test fun threadHeaderHidesAStaleEndingWhileItsRunIsInProgress() {
        val completed = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.session_run_status_completed)
        val state = mutableStateOf(ChatUiState(activeMode = OmniMode.CHAT, isProcessing = true,
            sessions = listOf(ChatSessionEntity(id = 61, title = "Refactor build", runStatus = RunEnding.COMPLETED)),
            currentSessionId = 61))
        compose.setContent { MaterialTheme { ChatConversation(state.value) } }
        compose.onNodeWithText("Refactor build").assertIsDisplayed()
        compose.onAllNodesWithText(completed).assertCountEquals(0)
        compose.runOnIdle { state.value = state.value.copy(isProcessing = false) }
        compose.onAllNodesWithText(completed).assertCountEquals(1)
    }

}
