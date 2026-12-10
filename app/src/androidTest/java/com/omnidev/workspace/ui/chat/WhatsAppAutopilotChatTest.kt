package com.omnidev.workspace.ui.chat

import com.omnidev.workspace.data.tools.ToolOrigin
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.omnidev.workspace.data.autopilot.NotificationAutopilot
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.repository.SettingsRepository
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.domain.engine.AgentPipeline
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WhatsAppAutopilotChatTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun composerOpensScopedSetupWithoutCallingProviderOrDispatchingATool() {
        val dispatches = AtomicInteger()
        val toolManager = object : ToolManager {
            override fun getToolDefinitions() = emptyList<ToolDefinition>()
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): Nothing {
                dispatches.incrementAndGet()
                error("Setting up the watch must not execute a tool")
            }
        }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val holder = ViewModelStore()
        lateinit var vm: ChatViewModel
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            vm = ChatViewModel(
                SettingsRepository(ctx),
                AgentPipeline(toolManager = toolManager, completionProvider = {
                    dispatches.incrementAndGet()
                    error("Setting up the watch must not invoke a model")
                }),
                completionProvider = {
                    dispatches.incrementAndGet()
                    error("Setting up the watch must not invoke a model")
                },
            ).also { holder.put("watch", it) }
        }
        try {
            compose.setContent { MaterialTheme { ChatScreen(vm) } }
            compose.onNodeWithContentDescription("Message Omni").performClick()
                .performTextInput("When Instinct messages me on WhatsApp, automatically reply")
            compose.onNodeWithContentDescription("Send").performClick()
            compose.waitUntil(5_000) { vm.uiState.value.messages.lastOrNull()?.role == MessageRole.ASSISTANT }
            if (NotificationAutopilot.supported(ctx)) {
                compose.onNodeWithText("Automatic replies are not available. You can start alerts instead.").assertIsDisplayed()
                compose.onNodeWithText("WhatsApp: Instinct").assertIsDisplayed()
                compose.onNodeWithText("Done").performClick()
            } else {
                assertEquals(
                    "WhatsApp Notification Autopilot is not available on this build or Android version. No watch or reply was started.",
                    vm.uiState.value.messages.last().content,
                )
            }
            compose.runOnIdle {
                assertEquals(null, vm.whatsAppWatchSetup.value)
                assertEquals(0, dispatches.get())
            }
        } finally {
            compose.runOnIdle { holder.clear() }
        }
    }
}
