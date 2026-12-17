package com.omnidev.workspace.domain.engine

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AgentOfflineRecoveryReplayTest {
    @Test fun `synthetic malformed then stalled provider produces one terminal no-progress error`() = runTest {
        val fixture = OfflineRecoveryFixture
        var requests = 0
        val followUp = mutableListOf<String>()
        val tools = OfflineRecoveryFixture.FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            if (++requests == 1) fixture.malformed() else {
                followUp += request.messages.flatMap { message -> message.toolResults }.map { it.output }
                followUp += request.messages.map { it.content }
                fixture.stalled()
            }
        }, config = AgentConfig(maxIterations = 10, enableRetry = false, enableMemoryTrimming = false))
        val events = pipeline.execute(fixture.GOAL, modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(emptyList<String>(), tools.dispatched)
        assertTrue(followUp.any { "MALFORMED_ARGUMENTS" in it })
        assertFalse(followUp.any { OfflineRecoveryFixture.PRIVATE_CANARY in it })
        val terminal = events.filterIsInstance<AgentEvent.Error>().single().message
        assertFalse(terminal, terminal.contains("NO_VERIFIED_PROGRESS"))
        assertFalse(terminal, terminal.contains("MALFORMED_ARGUMENTS"))
        assertTrue(terminal, terminal.contains("Nothing was opened or changed"))
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
        assertTrue(requests in 4..10)
    }
}
