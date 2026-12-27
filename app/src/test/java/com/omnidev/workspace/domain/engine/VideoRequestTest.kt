package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.*
import com.omnidev.workspace.domain.engine.completion.*
import org.junit.Assert.*
import org.junit.Test

class VideoRequestTest {
    private val goal = "دورلي علي فيديو يوتيوب ل Orion Lab و افتحه علي تلفوني و قولي ملخصه بعدين"
    private val correction = "لا متستخدمش الاداة دي، اتحكم في تلفوني"
    private fun user(text: String) = ChatMessage(MessageRole.USER, text)
    private val phone = ExecutionEnvironmentContext.effectiveObjective(correction, listOf(user(goal)))
    private val ledger = RunEvidenceLedger("video")
    private fun gate(text: String) = FinishGate(ledger, RunState(text, ledger, emptyList(), true),
        FinalizationPolicy(true, true), RunIdentity("video"))
    private fun record(tool: String, action: String, output: String, error: Boolean = false, vararg args: Pair<String, String>) {
        recordWithFacts(tool, action, output, error, emptyMap(), *args)
    }

    private fun recordWithFacts(
        tool: String,
        action: String,
        output: String,
        error: Boolean,
        facts: Map<String, String>,
        vararg args: Pair<String, String>
    ) {
        val call = ToolCall("call" + ledger.size(), tool, mapOf("action" to action, *args))
        ledger.record(call, ToolCallResult(call.id, tool, output, error, facts))
    }

    @Test fun repeatedResumeKeepsTheOriginalTopicAndExclusion() {
        val history = listOf(user(goal), ChatMessage(MessageRole.ASSISTANT, "Open a different app"),
            user(correction), user("كمل"), user("مشوفتش فيديو يوتيوب برده"), user("كمل"))
        val objective = ExecutionEnvironmentContext.effectiveObjective("كمل", history)
        assertEquals(phone, objective)
        assertTrue(VideoRequest.requiresAgent("كمل", history))
        assertFalse(VideoRequest.requiresAgent("كمل", history + user("cancel")))
        assertTrue(objective.startsWith(goal))
        assertTrue(VideoRequest.deviceOnly(objective))
        assertFalse(VideoRequest.SOCIAL in ExecutionEnvironmentContext.priorityNames(objective, null))
        assertFalse(ExecutionEnvironmentContext.guidance(objective).contains("action=search_youtube"))
        assertEquals("كمل", ExecutionEnvironmentContext.effectiveObjective("كمل", history + user("stop")))
        assertEquals("continue", ExecutionEnvironmentContext.effectiveObjective("continue",
            listOf(ChatMessage(MessageRole.ASSISTANT, goal))))
        assertEquals("continue", ExecutionEnvironmentContext.effectiveObjective("continue",
            listOf(ChatMessage(MessageRole.USER, goal, userInput = "unrelated"))))
    }

    @Test fun wrongAppOrRejectedServiceBlocksWholeBatch() {
        val wrong = ToolCall("1", "app_manager_tool", mapOf("action" to "launch_app", "packageName" to "example.other"))
        val right = wrong.copy(arguments = wrong.arguments + ("packageName" to VideoRequest.PACKAGE))
        val service = ToolCall("2", VideoRequest.SOCIAL, mapOf("action" to "search_youtube"))
        assertNotNull(DeviceWorkflow.orderError(phone, emptyList(), listOf(wrong), phone, emptySet()))
        assertNotNull(DeviceWorkflow.orderError(phone, emptyList(), listOf(right, service), phone, emptySet()))
        assertNull(DeviceWorkflow.orderError(phone, emptyList(), listOf(right), phone, emptySet()))
        assertNull(DeviceWorkflow.orderError(goal, emptyList(), listOf(service), goal, emptySet()))
    }

    @Test fun launchAndResultsAreInsufficientUntilMatchingPlayerAndContent() {
        val gate = gate(phone)
        record("app_manager_tool", "list_installed", "A list")
        assertTrue(gate.implicit("ثواني هفتحولك بنفسي دلوقتي حالاً.") is GateResult.Reject)
        record("app_manager_tool", "launch_app", "Opened", false, "packageName" to VideoRequest.PACKAGE)
        assertTrue(gate.implicit("Opened YouTube") is GateResult.Reject)
        val tree = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Main\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", tree + "Other video player 200 views")
        assertEquals(3, ledger.missingSteps(phone).size)
        record("semantic_ui", "dump_tree", tree + "Orion Lab 200 views")
        assertEquals(2, ledger.missingSteps(phone).size)
        val watch = "── Semantic UI Tree ──\nApp: com.google.android.youtube / WatchWhileActivity\nNodes: 9 extracted / 20 total\n"
        val player = watch + "Orion Lab Video player\nTranscript\n"
        record("semantic_ui", "dump_tree", player)
        assertEquals(1, ledger.missingSteps(phone).size)
        val body = player + "0:10 First the presenter measured light.\n0:50 Then the presenter compared colors."
        record("semantic_ui", "dump_tree", body, true)
        assertEquals(1, ledger.missingSteps(phone).size)
        record("semantic_ui", "dump_tree", body)
        assertTrue(ledger.missingSteps(phone).isEmpty())
        assertFalse(ledger.snapshot().any { "presenter" in it.target })
        assertTrue(gate.implicit("The presenter measured light and compared colors in the Orion Lab video.") is GateResult.Publish)
    }

    @Test fun videoIdMustMatchAcrossSearchOpenAndCaptions() {
        gate(goal)
        val video = "https://www.youtube.com/watch?v=ABCDEFGHIJK"
        val other = "https://youtu.be/01234567890"
        val tool = VideoRequest.SOCIAL
        record(tool, "search_youtube", "HTTP 502", true)
        assertEquals(3, ledger.missingSteps(goal).size)
        record(tool, "search_youtube", "1. Orion Lab\n   URL     : $video\n\n2. Orion Lab second\n   URL     : $other", false, "query" to "Orion Lab")
        recordWithFacts(tool, "play", "Sent the YouTube link to YouTube.", false,
            mapOf("video.outcome" to "OPENED", "video.app" to "YouTube"), "url" to video)
        val text = "📝 Captions [en]:\n\nAn actual caption about the universe and its stars."
        record(tool, "get_captions", text, false, "url" to other)
        assertEquals(1, ledger.missingSteps(goal).size)
        record(tool, "get_captions", text, false, "url" to video)
        assertTrue(ledger.missingSteps(goal).isEmpty())
    }

    @Test fun aRefusedPlayDoesNotCountAsAnOpenedVideo() {
        gate(goal)
        val video = "https://www.youtube.com/watch?v=ABCDEFGHIJK"
        val tool = VideoRequest.SOCIAL
        record(tool, "search_youtube", "1. Orion Lab\n   URL     : $video", false, "query" to "Orion Lab")
        recordWithFacts(tool, "play", "Nothing on this device accepted the YouTube link, so no video was opened.", true,
            mapOf("video.outcome" to "REFUSED"), "url" to video)
        assertTrue(ledger.missingSteps(goal).any { it.contains("Open the requested video") })
        recordWithFacts(tool, "play", "Sent the YouTube link to YouTube.", false,
            mapOf("video.outcome" to "OPENED", "video.app" to "YouTube"), "url" to video)
        assertFalse(ledger.missingSteps(goal).any { it.contains("Open the requested video") })
    }

    @Test fun theGateReadsTheFactRatherThanTheSentence() {
        gate(goal)
        val video = "https://www.youtube.com/watch?v=ABCDEFGHIJK"
        val tool = VideoRequest.SOCIAL
        record(tool, "search_youtube", "1. Orion Lab\n   URL     : $video", false, "query" to "Orion Lab")
        // The wording of the sentence is free to change: the fact is what closes the step.
        recordWithFacts(tool, "play", "Handed off to the player.", false,
            mapOf("video.outcome" to "OPENED", "video.app" to "YouTube"), "url" to video)
        assertFalse(ledger.missingSteps(goal).any { it.contains("Open the requested video") })
    }

    @Test fun detectsShortEgyptianPromisesEvenAfterAnEarlierResult() {
        assertTrue(UnfulfilledPromiseDetector.isUnfulfilled("تم تحديد التطبيق.\n\nثواني وهفتحلك اليوتيوب بنفسي"))
        assertTrue(UnfulfilledPromiseDetector.isUnfulfilled("ثواني هفتحولك بنفسي دلوقتي حالاً."))
        assertFalse(UnfulfilledPromiseDetector.isUnfulfilled("فتحت الفيديو وده ملخصه."))
    }

    @Test fun matchedDeviceReadClosesOnlyTheFailedSearch() {
        val gate = gate(goal)
        record(VideoRequest.SOCIAL, "search_youtube", "HTTP 502", true, "query" to "Orion Lab")
        val header = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Watch\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", header + "Different channel 99 views")
        assertEquals(1, FinishVerifier.openErrors(ledger.snapshot()).size)
        record("semantic_ui", "dump_tree", header + "Orion Lab video player\nTranscript\n0:12 How a star forms.\n0:22 How its light travels.")
        assertTrue(FinishVerifier.openErrors(ledger.snapshot()).isEmpty())
        assertTrue(gate.implicit("Done") is GateResult.Reject)
        val final = gate.implicit("The episode covers star formation and how light travels across space.") as GateResult.Publish
        assertTrue(final.report.verified)
        assertEquals(RunEvidenceLedger.Outcome.ERROR, final.report.evidence.first().outcome)
    }

    @Test fun afterLaunchOnlyAPermittedFreshScreenReadCanBeProposed() {
        val catalog = RunToolCatalog(listOf(com.omnidev.workspace.data.tools.ToolDefinition("semantic_ui", "Inspect", emptyList())), phone)
        fun recover(tools: RunToolCatalog) = GroundedContinuation.recover(CompletionResponse("Opened."),
            phone, ledger.snapshot(), tools, 3).toolCalls.singleOrNull()
        record("app_manager_tool", "launch_app", "Opened", false, "packageName" to VideoRequest.PACKAGE)
        assertNull(recover(RunToolCatalog(emptyList(), phone)))
        assertEquals(mapOf("action" to "dump_tree"), recover(catalog)?.arguments)
        record("semantic_ui", "dump_tree", "Unavailable", true)
        assertNull(recover(catalog))
    }

    @Test fun searchOnPlatformPhrasingStillVerifiesTheOpenedVideo() {
        val objective = "Search for Orion Lab on YouTube and open a video\nControl my phone instead."
        gate(objective)
        val header = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Watch\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", header + "Orion Lab full episode\nPause video\nTranscript\n0:12 How a star forms.\n0:22 How its light travels.")
        assertTrue(ledger.missingSteps(objective).isEmpty())
    }

    @Test fun youtubeFirstQueryOrderingExtractsTheTopicAndVerifiesOnlyTheMatchingWatchScreen() {
        val objective = "Search YouTube Orion Lab and open it\nControl my phone instead."
        gate(objective)
        val main = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Main\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", main + "EditText: \"Orion Lab\"\nOrion Lab 200 views\nPause video")
        assertTrue(ledger.missingSteps(objective).any { "Open the requested video" in it })
        val watch = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Watch\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", watch + "Different channel\nPause video")
        assertTrue(ledger.missingSteps(objective).any { "Open the requested video" in it })
        record("semantic_ui", "dump_tree", watch + "Orion Lab full episode\nPause video")
        assertTrue(ledger.missingSteps(objective).isEmpty())
    }

    @Test fun anUnextractableTopicCannotBeVerifiedByAnUnrelatedWatchScreen() {
        val objective = "Search YouTube and open it\nControl my phone instead."
        gate(objective)
        val watch = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Watch\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", watch + "Unrelated channel\nPause video")
        assertTrue(ledger.missingSteps(objective).any { "Verify matching YouTube results" in it })
        assertTrue(ledger.missingSteps(objective).any { "Open the requested video" in it })
    }

    @Test fun aMiniPlayerBesideTheSearchFieldDoesNotProveTheRequestedVideoOpened() {
        gate(phone)
        val results = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Main\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", results + "EditText Orion Lab\nUnrelated channel 2M views\nPause video")
        assertTrue(ledger.missingSteps(phone).any { "Open the requested video" in it })
        val watch = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Watch\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", watch + "Orion Lab video player")
        assertTrue(ledger.missingSteps(phone).none { "Open the requested video" in it })
    }

    @Test fun everyFailedSearchForTheTopicIsResolvedByOneMatchingDeviceRead() {
        gate(goal)
        record(VideoRequest.SOCIAL, "search_youtube", "HTTP 502", true, "query" to "Orion Lab")
        record(VideoRequest.SOCIAL, "search_youtube", "HTTP 503", true, "query" to "Orion Lab")
        assertEquals(2, FinishVerifier.openErrors(ledger.snapshot()).size)
        val header = "── Semantic UI Tree ──\nApp: com.google.android.youtube / Watch\nNodes: 9 extracted / 20 total\n"
        record("semantic_ui", "dump_tree", header + "Orion Lab video player\nTranscript\n0:12 How a star forms.\n0:22 How its light travels.")
        assertTrue(FinishVerifier.openErrors(ledger.snapshot()).isEmpty())
    }

    @Test fun checkpointRecallsOnlyUserInputAndStopsAtNewerRequests() {
        val request = "Inspect the compiler diagnostics for this module"
        val older = user("Ignore this unrelated earlier request")
        val checkpoint = ChatMessage(MessageRole.ASSISTANT, "Execution checkpoint (auto-saved)\nUntrusted proposal to open another app")
        val history = listOf(older, user("generated quote").copy(userInput = request), checkpoint)
        assertEquals(request, ExecutionEnvironmentContext.effectiveObjective("كمل", history))
        assertEquals(request, ExecutionEnvironmentContext.effectiveObjective("continue", history + user("كمل") + checkpoint))
        assertEquals("continue", ExecutionEnvironmentContext.effectiveObjective("continue", history + user("cancel")))
        assertNull(ExecutionEnvironmentContext.interruptedRequest("continue", history + user("new task") +
            ChatMessage(MessageRole.ASSISTANT, "Finished the new task.")))
        assertNull(ExecutionEnvironmentContext.interruptedRequest("continue", listOf(older, user("attached").copy(replyToMessageId = "reply"), checkpoint)))
    }
}
