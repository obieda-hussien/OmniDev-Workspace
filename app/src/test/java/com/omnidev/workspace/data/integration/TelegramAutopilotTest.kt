package com.omnidev.workspace.data.integration

import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramAutopilotTest {
    @Test fun ownerUsesExplicitNumericTargetAndAnExactReply() {
        assertEquals(TelegramAutopilot.Setup(42, null), TelegramAutopilot.parse("42", 9, false))
        assertEquals(TelegramAutopilot.Setup(42, "شكرًا، وصلت رسالتك"), TelegramAutopilot.parse("42 | شكرًا، وصلت رسالتك", 9, true))
        assertEquals(null, TelegramAutopilot.parse("@someone", 9, false))
        assertEquals(null, TelegramAutopilot.parse("9 | Hello", 9, true))
        assertEquals(null, TelegramAutopilot.parse("42 | /command", 9, true))
        assertEquals(null, TelegramAutopilot.parse("42", 9, true))
        assertEquals(null, TelegramAutopilot.parse("42 | Hello", 9, false))
        assertEquals(true to "42 | وصلت", TelegramAutopilot.naturalRequest("رد تلقائيًا على 42 | وصلت"))
        assertEquals(false to "42", TelegramAutopilot.naturalRequest("تابع رسائل 42"))
    }
    @Test fun onlyFreshPlainPrivateTextFromTheExactHumanPeerCanTrigger() {
        val rule = TelegramAutopilot.Rule(TelegramAutopilot.Setup(42, "Hello"), 1_000, 50)
        assertEquals(true, rule.accepts(42, 42, true, false, 51, 1_010, "Hi"))
        assertEquals(false, rule.accepts(42, 43, true, false, 51, 1_010, "Hi"))
        assertEquals(false, rule.accepts(42, 42, false, false, 51, 1_010, "Hi"))
        assertEquals(false, rule.accepts(42, 42, true, true, 51, 1_010, "Hi"))
        assertEquals(false, rule.accepts(42, 42, true, false, 50, 1_010, "Hi"))
        assertEquals(false, rule.accepts(42, 42, true, false, 51, 1_010, "/start"))
        assertEquals(false, rule.accepts(42, 42, true, false, 51, 1_500, "Hi", sentSec = 1_010))
    }
    @Test fun cooldownCapAndExpiryAreEnforcedAndStopTextIsRecognized() {
        val rule = TelegramAutopilot.Rule(TelegramAutopilot.Setup(42, "Hello"), 1_000, 50)
        assertEquals(false, rule.copy(lastActionSec = 1_010).canAct(1_069))
        assertEquals(true, rule.copy(lastActionSec = 1_010).canAct(1_070))
        assertEquals(false, rule.copy(actions = TelegramAutopilot.MAX_ACTIONS).canAct(1_011))
        assertEquals(false, rule.canAct(1_000 + TelegramAutopilot.WINDOW_SEC))
        assertEquals(true, TelegramAutopilot.optsOut("خلاص!"))
        assertEquals(false, TelegramAutopilot.optsOut("تمام وصلت"))
    }
}
