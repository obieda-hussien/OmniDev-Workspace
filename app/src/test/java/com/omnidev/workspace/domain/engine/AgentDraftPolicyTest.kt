package com.omnidev.workspace.domain.engine

import org.junit.Assert.*
import org.junit.Test

class AgentDraftPolicyTest {
    @Test fun `the logged tool tag never appears in a streamed draft`() {
        val stream = AgentDraftStream()
        assertEquals("", stream.accept("<omni_tool"))
        assertEquals("", stream.accept("""_call>{"name":"brain_recall_episodes","arguments":{"query":"git clone github repository","prefer_success":"true"}}</omni_tool_call>"""))
        val prose = AgentDraftStream()
        assertEquals("", prose.accept("<"))
        assertEquals("<p>Text", prose.accept("p>Text"))
    }

    @Test fun `fragmented JSON proposals and fenced drafts never stream as executed actions`() {
        val s = AgentDraftStream()
        assertEquals("", s.accept(" \n"))
        assertEquals("", s.accept("{"))
        assertTrue(s.hiddenEnvelope)
        assertEquals("", s.accept("\"omni_operation\":{} } Done, payment saved"))
        assertEquals("", AgentDraftStream().accept("```json\n{}"))
    }
    @Test fun `normal prose remains intact across chunks`() {
        val s = AgentDraftStream()
        assertEquals("", s.accept(" \n"))
        assertEquals(" \nChecking", s.accept("Checking"))
        assertEquals(" the page", s.accept(" the page"))
        assertFalse(s.hiddenEnvelope)
    }
    @Test fun `checkpoint drops mixed tool prose and redacts ordinary interrupted drafts`() {
        val draft = """{"omni_operation":{"intent":"headless_browser","arguments":{"action":"screenshot"}}} Page opened and payment saved"""
        val kept = AgentDraftPolicy.checkpointDraft(draft)
        assertFalse(kept.contains("payment saved")); assertFalse(kept.contains("headless_browser"))
        assertTrue(kept.contains("unexecuted"))
        assertFalse(AgentDraftPolicy.checkpointDraft("token=secretvalue").contains("secretvalue"))
        assertTrue(AgentDraftPolicy.checkpointDraft("x".repeat(20_000)).length <= 4_000)
    }
}
