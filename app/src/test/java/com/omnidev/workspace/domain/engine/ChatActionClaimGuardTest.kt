package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatActionClaimGuardTest {

    @Test
    fun `a promise of future action is a claim`() {
        assertTrue(ChatActionClaimGuard.claimsAction("I'll open YouTube on your phone and find the video."))
        assertTrue(ChatActionClaimGuard.claimsAction("Let me search that for you now."))
        assertTrue(ChatActionClaimGuard.claimsAction("سأفتح يوتيوب وأشغل الفيديو"))
    }

    @Test
    fun `a success claim with nothing behind it is a claim`() {
        assertTrue(ChatActionClaimGuard.claimsAction("The request will be ready in a few seconds."))
        assertTrue(ChatActionClaimGuard.claimsAction("Your video is ready."))
        assertTrue(ChatActionClaimGuard.claimsAction("I've opened the app for you."))
        assertTrue(ChatActionClaimGuard.claimsAction("All done."))
    }

    @Test
    fun `a past tense about the world is not a claim about the assistant`() {
        assertFalse(ChatActionClaimGuard.claimsAction("Python was created by Guido van Rossum."))
        assertFalse(ChatActionClaimGuard.claimsAction("The bridge was completed in 1937."))
        assertFalse(ChatActionClaimGuard.claimsAction("Kotlin was released by JetBrains."))
    }

    @Test
    fun `plain knowledge and honest refusals are not claims`() {
        assertFalse(ChatActionClaimGuard.claimsAction("Instinct AI is a project that runs on your phone."))
        assertFalse(ChatActionClaimGuard.claimsAction(""))
        assertFalse(ChatActionClaimGuard.claimsAction(ChatActionClaimGuard.honest(canEscalate = true)))
        assertFalse(ChatActionClaimGuard.claimsAction(ChatActionClaimGuard.honest(canEscalate = false)))
    }

    @Test
    fun `the honest answer only offers a hand-off the build can make`() {
        assertTrue(ChatActionClaimGuard.honest(canEscalate = true).contains("hand this to Agent mode"))
        assertFalse(ChatActionClaimGuard.honest(canEscalate = false).contains("hand this to Agent mode"))
        assertTrue(ChatActionClaimGuard.honest(canEscalate = false).contains("does not include"))
    }
}

class ChatDeviceIntentTest {

    @Test
    fun `the recorded request needs the phone`() {
        assertTrue(ChatDeviceIntent.needsDevice("find a YouTube video for Instinct AI, open it on my phone, then summarise it"))
        assertTrue(ChatDeviceIntent.needsDevice("control my phone"))
        assertTrue(ChatDeviceIntent.needsDevice("افتح يوتيوب وشغل أول فيديو"))
    }

    @Test
    fun `looking something up on YouTube stays in chat`() {
        assertFalse(ChatDeviceIntent.needsDevice("Find YouTube videos about Kotlin coroutines"))
        assertFalse(ChatDeviceIntent.needsDevice("search youtube for a video about Compose animations"))
    }

    @Test
    fun `questions and plain work do not`() {
        assertFalse(ChatDeviceIntent.needsDevice("how do I open YouTube on my phone"))
        assertFalse(ChatDeviceIntent.needsDevice("summarise this article about Compose"))
        assertFalse(ChatDeviceIntent.needsDevice("do not open anything, just explain the build"))
        assertFalse(ChatDeviceIntent.needsDevice(""))
    }

    @Test
    fun `chat cannot act on the device by itself`() {
        assertFalse(ChatDeviceIntent.chatCanAct())
    }
}
