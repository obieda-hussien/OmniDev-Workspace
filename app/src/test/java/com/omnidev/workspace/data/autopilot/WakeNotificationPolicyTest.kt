package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.background.BackgroundChatRun
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A watch that did nothing must not notify. Only work done, a failure, or a decision he has to
 * make is worth his phone.
 */
class WakeNotificationPolicyTest {

    @Test
    fun aWakeThatOnlyReadStaysQuiet() {
        assertFalse(WakeNotificationPolicy.shouldNotify(BackgroundChatRun.STATE_COMPLETED, didWork = false))
    }

    @Test
    fun aWakeThatDidSomethingSpeaksUp() {
        assertTrue(WakeNotificationPolicy.shouldNotify(BackgroundChatRun.STATE_COMPLETED, didWork = true))
    }

    @Test
    fun aFailedWakeAlwaysSpeaksUp() {
        assertTrue(WakeNotificationPolicy.shouldNotify(BackgroundChatRun.STATE_FAILED, didWork = false))
        assertTrue(WakeNotificationPolicy.shouldNotify(BackgroundChatRun.STATE_FAILED, didWork = true))
    }

    @Test
    fun stoppingItHimselfIsNotNews() {
        assertFalse(WakeNotificationPolicy.shouldNotify(BackgroundChatRun.STATE_CANCELLED, didWork = true))
    }
}
