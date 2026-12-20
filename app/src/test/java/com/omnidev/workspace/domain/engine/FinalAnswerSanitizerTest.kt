package com.omnidev.workspace.domain.engine

import org.junit.Assert.*
import org.junit.Test

class FinalAnswerSanitizerTest {
    @Test fun `strips tagged calls without leaking arguments after an embedded closing tag`() {
        val envelope = """<omni_tool_call>{"name":"write_file","arguments":{"text":"quoted \"</omni_tool_call>private payload with ``` and \\"}}</omni_tool_call>"""
        val fence = "```"
        assertEquals("Before After", FinalAnswerSanitizer.clean("Before " + envelope + "After", emptySequence()))
        assertEquals("Before\nAfter", FinalAnswerSanitizer.clean("Before\n" + fence + "json\n$envelope\n$fence\nAfter", emptySequence()))
        assertEquals("Before", FinalAnswerSanitizer.clean("Before " + envelope.removeSuffix("</omni_tool_call>"), emptySequence()))
    }

    @Test fun `removes tool envelopes and run log lines`() {
        val raw = "تمام\n[+120ms] PHASE  ANALYZE — x\n```json\n{\"omni_tool_call\":{\"name\":\"a\",\"arguments\":{}}}\n```\nbefore {\"omni_tool_call\":{\"name\":\"b\",\"arguments\":{\"s\":\"}\"}}} after"
        val clean = FinalAnswerSanitizer.clean(raw, emptySequence())
        assertFalse(clean.contains("omni_tool_call"))
        assertFalse(clean.contains("PHASE"))
        assertTrue(clean.contains("before") && clean.contains("after"))
    }

    @Test fun `protocol-only output creates no bubble and carries a failure reason`() {
        for (raw in listOf(
            """{"omni_tool_call":{"name":"semanticui","arguments":{"query":"chat"}}}""",
            """{"omni_call": }"""
        )) {
            val display = FinalAnswerSanitizer.prepare(raw, emptySequence())
            assertEquals("", display.content)
            assertTrue(display.protocolOnly)
            assertNotNull(display.failureReason)
        }
    }

    @Test fun `prose surrounding a protocol envelope remains a user answer`() {
        val display = FinalAnswerSanitizer.prepare("""Opening chat now. {"tool_call":{"name":"semanticui","arguments":{}}}""", emptySequence())
        assertEquals("Opening chat now.", display.content)
        assertFalse(display.protocolOnly)
        assertNull(display.failureReason)
    }

    @Test fun `removing tool objects preserves authored paragraph breaks`() {
        val raw = "First paragraph.\n\n{\"tool_call\":{\"name\":\"read_file\",\"arguments\":{}}}\n\nSecond paragraph."
        assertEquals("First paragraph.\n\nSecond paragraph.", FinalAnswerSanitizer.clean(raw, emptySequence()))
    }

    @Test fun `inline protocol fragments leave one separating space`() {
        val raw = """Before {"omni_tool_call":{"name":"lookup","arguments":{}}} middle"""
        val clean = FinalAnswerSanitizer.clean(raw, emptySequence())
        assertEquals("Before middle", clean)
        assertFalse(clean.contains("\n"))
    }

    @Test fun `paragraph break and indented code survive a removed artifact line`() {
        val envelope = """{"tool_call":{"name":"lookup","arguments":{}}}"""
        val code = "    val answer = 42\n    println(answer)"
        val raw = "First paragraph.\n\n$envelope\n\n$code"
        assertEquals("First paragraph.\n\n$code", FinalAnswerSanitizer.clean(raw, emptySequence()))
        assertTrue(FinalAnswerSanitizer.clean(raw, emptySequence()).contains("    val answer = 42\n    println(answer)"))
    }

    @Test fun `strips all emitted envelope dialects and submitted calls header but preserves prose`() {
        val raw = """Before {"omni_call":{"name":"semanticui","arguments":{"query":"chat"}}} middle {"omnitool/call":{"name":"semanticui","arguments":{}}} {"tool_call":{"name":"semanticui","arguments":{}}} {"name":"semanticui","arguments":{}}
Submitted calls:
{"name":"semanticui","arguments":{"query":"chat"}}
After"""
        val clean = FinalAnswerSanitizer.clean(raw, emptySequence())
        assertEquals("Before middle\nAfter", clean)
        assertFalse(clean.contains("Submitted calls"))
        assertFalse(clean.contains("arguments"))
    }

    @Test fun `source-less sanitation never deletes foreign scripts`() {
        val answer = "שלום 文件内容"
        assertEquals(answer, FinalAnswerSanitizer.clean(answer, emptySequence()))
        assertEquals(answer, FinalAnswerSanitizer.clean(answer, sequenceOf("")))
    }

    @Test fun `strips accidental cjk characters`() {
        val clean = FinalAnswerSanitizer.clean("Result with \u6c49\u5b57 and normal English.", sequenceOf("Result with normal English."))
        assertFalse(clean.any {
            it.code in 0x3400..0x4DBF ||
                it.code in 0x4E00..0x9FFF ||
                it.code in 0xF900..0xFAFF
        })
        assertTrue(clean.contains("normal English"))
    }

        @Test fun `preserves sourced script fragments and removes unrelated drift`() {
        val raw = "Open \u6587\u4ef6.txt or \u05e9\u05dc\u05d5\u05dd.md. Result: \u0e44\u0e17\u0e22. Drift: \u6f22\u5b57."
        val sources = sequenceOf("Please read \u6587\u4ef6.txt", "Output: \u05e9\u05dc\u05d5\u05dd.md, \u0e44\u0e17\u0e22")
        assertEquals(raw.replace("\u6f22\u5b57", ""), FinalAnswerSanitizer.clean(raw, sources))
    }

        @Test fun `keeps script fragments in quotes and code`() {
        val quoted = "“\u6587\u4ef6” and \"\u05e9\u05dc\u05d5\u05dd\" and `\u0e44\u0e17\u0e22`\n\n> \u6587\u4ef6\n\n```\n\u0e44\u0e17\u0e22\n```"
        assertEquals(quoted, FinalAnswerSanitizer.clean(quoted, emptySequence()))
        assertEquals(quoted, FinalAnswerSanitizer.clean("\u6f22\u5b57 " + quoted, sequenceOf(quoted)))
    }

    @Test fun `closes unbalanced fences and strips hebrew and thai letters`() {
        val clean = FinalAnswerSanitizer.clean("النتيج\u05d4 \u05D1\u05E6\u05D5\u05E8\u05D4 تمام\nكود:\n```kotlin\nval x = 1", sequenceOf("النتيجة تمام كود"))
        assertFalse(clean.any { it in '\u0590'..'\u05FF' })
        assertTrue(clean.trimEnd().endsWith("```"))
        assertTrue(clean.contains("\n\n```kotlin"))
    }

    @Test fun `a code answer keeps its own braces`() {
        val answer = "Here is the shape:\n\n```kotlin\nfun main() {\n    println(1)\n}\n```\n"
        val cleaned = FinalAnswerSanitizer.clean(answer, emptySequence())
        assertTrue(cleaned.contains("fun main() {"))
        assertTrue(cleaned.contains("\n}\n"))
    }

    @Test fun protocolCleanupPreservesIndentedCodeAndDoesNotRespacePlainAnswers() {
        val code = "    val answer = 42\n    println(answer)"
        val answerWithEnvelope = "Intro.\n\n{\"tool_call\":{\"name\":\"lookup\",\"arguments\":{}}}\n\nCode:\n$code\n\nDone."
        val cleaned = FinalAnswerSanitizer.clean(answerWithEnvelope, emptySequence())
        assertTrue(cleaned.contains(code))
        assertEquals("Intro.\n\nCode:\n$code\n\nDone.", cleaned)

        val indentedWithoutEnvelope = "Intro.\n\nCode:\n$code\n\nDone."
        assertEquals(indentedWithoutEnvelope, FinalAnswerSanitizer.clean(indentedWithoutEnvelope, emptySequence()))
    }

    @Test fun activeObjectStripperRemovesTaggedBareWrappersAndBraceMatchedNestedCalls() {
        val wrappers = listOf("omni_tool_call", "omni_call", "omnitool/call", "tool_call")
        for (wrapper in wrappers) {
            val call = """{"$wrapper":{"name":"inspect","arguments":{"script":"print(\"}\")","nested":{"value":"}"}}}}"""
            val cleaned = FinalAnswerSanitizer.stripToolCallObjects("Before $call After")
            assertEquals("Before After", cleaned)
            assertFalse(cleaned.contains(wrapper))
        }

        val bareCall = """{"name":"inspect","arguments":{"script":"print(\"}\")","nested":{"value":"}"}}}"""
        assertEquals("Before After", FinalAnswerSanitizer.stripToolCallObjects("Before $bareCall After"))
    }

    @Test fun `a tool call object is removed without eating the prose around it`() {
        val answer = "Checking that now. {\"name\": \"search\", \"arguments\": {\"query\": \"x\"}} The rest is prose."
        val cleaned = FinalAnswerSanitizer.clean(answer, emptySequence())
        assertFalse(cleaned.contains("\"arguments\""))
        assertTrue(cleaned.contains("Checking that now."))
        assertTrue(cleaned.contains("The rest is prose."))
    }
}
