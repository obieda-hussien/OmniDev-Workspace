package com.omnidev.workspace.data.integration

import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramRunControlTest {
    @Test fun readOnlyCommandsStayAvailableWhileBusy() {
        for (command in listOf("status", "sessions", "help", "mode")) {
            assertEquals(TelegramRunControl.Route.COMMAND, TelegramRunControl.route(command, true))
        }
    }

    @Test fun cancelIsOutOfBandAndPendingRunDoesNotAcceptConflictingWork() {
        assertEquals(TelegramRunControl.Route.CANCEL, TelegramRunControl.route("cancel", true))
        assertEquals(TelegramRunControl.Route.CANCEL, TelegramRunControl.route("cancel", false))
        assertEquals(TelegramRunControl.Route.BUSY, TelegramRunControl.route("new_session", true))
        assertEquals(TelegramRunControl.Route.BUSY, TelegramRunControl.route("mode_swarm", true))
        assertEquals(TelegramRunControl.Route.BUSY, TelegramRunControl.route(null, true))
        assertEquals(TelegramRunControl.Route.START, TelegramRunControl.route(null, false))
        assertEquals(TelegramRunControl.Route.COMMAND, TelegramRunControl.route("mode_swarm", false))
    }

    @Test fun explicitBrowserActionsNeedEvidenceButQuestionsDoNot() {
        val needsEvidence = TelegramRunControl::needsBrowserAction
        assertEquals(true, needsEvidence("سجل الدخول في جيتهوب في المتصفح الخفي كده"))
        assertEquals(true, needsEvidence("افتح GitHub في المتصفح الخفي"))
        assertEquals(true, needsEvidence("Open github.com in the existing incognito tab"))
        assertEquals(true, needsEvidence("خش على جيتهوب في headless_browser"))
        assertEquals(false, needsEvidence("ايه الفرق بين المتصفح العادي والخفي؟"))
        assertEquals(false, needsEvidence("Can you explain how the browser opens URLs?"))
        assertEquals(false, needsEvidence("افتح يوتيوب و ابعتلي اسكرين شوت"))
    }

    @Test fun onlyKnownDisabledErrorSuggestsBotFather() {
        val hint = TelegramRunControl::contactRejection
        assertEquals(
            "Telegram says bot-to-bot communication is disabled. Enable Bot-to-Bot Communication Mode in @BotFather for both bots. If the other bot is not yours, its owner must enable it.",
            hint(400, "Bad Request: USER_BOT_TO_BOT_DISABLED", true),
        )
        assertEquals(
            "Telegram could not find that bot chat. Verify the bot username. No message was sent.",
            hint(400, "Bad Request: chat not found", true),
        )
        assertEquals(
            "Telegram rejected the message (code 400). No message was sent.",
            hint(400, "unexpected detail that should not be forwarded", true),
        )
    }
}
