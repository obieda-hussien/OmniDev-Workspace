package com.omnidev.workspace.data.integration

import org.junit.Assert.*
import org.junit.Test

class TelegramTextCheckpointTest {
    private class Disk : TelegramTextCheckpoint.Store {
        var saved: String? = null
        var writable = true
        override fun read(): String? = saved
        override fun write(value: String) {
            check(writable)
            saved = value
        }
    }

    @Test fun processStopsAfterTelegramAcceptedBeforeReceiptThenResumeNeverSends() {
        val disk = Disk()
        var sends = 0
        val first = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.Start, first.begin(10))
        sends++ // fake Telegram accepted, app dies before it can persist the reply
        val restarted = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.Uncertain(10), restarted.begin(10))
        assertEquals(TelegramTextCheckpoint.Decision.Uncertain(10), restarted.begin(11))
        assertEquals(1, sends)
        assertFalse(restarted.acknowledge(11))
        assertTrue(restarted.acknowledge(10))
        assertEquals(TelegramTextCheckpoint.Decision.AlreadyChecked, restarted.begin(10))
        assertEquals(TelegramTextCheckpoint.Decision.Start, restarted.begin(12))
    }

    @Test fun positiveReceiptSurvivesRestartAndDoesNotAuthorizeAnotherSend() {
        val disk = Disk()
        val first = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.Start, first.begin(10))
        first.complete(10, 311)
        val reopened = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.PriorReceipt(311), reopened.begin(10))
        assertEquals(TelegramTextCheckpoint.Decision.AlreadyChecked, reopened.begin(9))
        assertEquals("10:311", disk.saved)
    }

    @Test fun verifiedRejectionStillDoesNotPermitAutomaticRetry() {
        val disk = Disk()
        val first = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.Start, first.begin(8))
        assertTrue(first.reject(8))
        val reopened = TelegramTextCheckpoint(disk)
        assertTrue(reopened.status()!!.rejected)
        assertEquals(TelegramTextCheckpoint.Decision.AlreadyChecked, reopened.begin(8))
        assertEquals(TelegramTextCheckpoint.Decision.Start, reopened.begin(9))
    }

    @Test fun unavailableOrCorruptStorageCannotAuthorizeSend() {
        val disk = Disk().also { it.writable = false }
        assertEquals(TelegramTextCheckpoint.Decision.Unavailable, TelegramTextCheckpoint(disk).begin(10))
        disk.writable = true
        disk.saved = "unexpected"
        assertEquals(TelegramTextCheckpoint.Decision.Unavailable, TelegramTextCheckpoint(disk).begin(10))
    }

    @Test fun replayCannotSupersedeLaterRequestsAndNoFalseSuccessWhenCommitFails() {
        val disk = Disk()
        var checkpoint = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.Start, checkpoint.begin(1))
        disk.writable = false
        assertFalse(checkpoint.complete(1, 123))
        checkpoint = TelegramTextCheckpoint(disk)
        assertEquals(TelegramTextCheckpoint.Decision.Uncertain(1), checkpoint.begin(22))
        assertFalse(checkpoint.complete(22, 124))
        assertFalse(checkpoint.complete(1, 0))
        assertFalse(checkpoint.acknowledge(1))
    }
}
