package com.omnidev.workspace.domain.planning

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What counts as a plan in a model's answer.
 *
 * A chat model fences its JSON, or writes "Here is the plan:" and then the object, or adds a field it
 * thinks is helpful. All three are the same plan in a different envelope, and refusing them was our
 * strictness, not the model's mistake: the strict decoder and a fence that had to be the whole answer
 * turned each of them into MALFORMED_JSON, and on a device that ended the run.
 *
 * What this does not forgive: prose with no object in it. Nothing is invented from an answer that does
 * not contain a plan, and the run still ends with the reason planning gave.
 */
class PlanCodecDecodeTest {
    private fun plan(steps: List<PlannedStep> = listOf(
        PlannedStep("S1", "Open the app", emptyList(), "The app is in the foreground", "The screen shows it",
            StepPolicy(listOf("CORE")))
    )) = StructuredPlan("Open the app", "Open it and check the screen", listOf("Do not clear data"), steps)

    private val json = PlanCodec.json.encodeToString(plan())

    @Test fun `a bare object is a plan`() {
        val decoded = PlanCodec.decode(json)
        assertNotNull(decoded)
        assertEquals("Open the app", decoded!!.objective)
        assertEquals(1, decoded.steps.size)
    }

    @Test fun `a fenced object is the same plan`() {
        assertNotNull(PlanCodec.decode("```json\n$json\n```"))
        assertNotNull(PlanCodec.decode("```\n$json\n```"))
    }

    @Test fun `a sentence before a fenced object is the same plan`() {
        val answer = "Here is the plan for that:\n\n```json\n$json\n```\n\nLet me know if you want changes."
        assertEquals("Open the app", PlanCodec.decode(answer)?.objective)
    }

    @Test fun `a sentence before a bare object is the same plan`() {
        val answer = "Sure! I will do it like this:\n$json\nThat should work."
        assertEquals("Open the app", PlanCodec.decode(answer)?.objective)
    }

    @Test fun `a field the model added does not lose the plan`() {
        val withExtra = json.dropLast(1) + ",\"confidence\":0.9}"
        assertEquals("Open the app", PlanCodec.decode(withExtra)?.objective)
    }

    @Test fun `braces inside a string do not end the object early`() {
        val tricky = plan(listOf(PlannedStep("S1", "Search for {braces} in the text", emptyList(),
            "A result {with} braces", "The screen shows the search", StepPolicy(listOf("CORE")))))
        val answer = "Here you go:\n" + PlanCodec.json.encodeToString(tricky)
        assertEquals("Search for {braces} in the text", PlanCodec.decode(answer)?.steps?.single()?.description)
    }

    @Test fun `a brace group before the plan does not hide it`() {
        val answer = "A {brief} outline follows:\n\n$json\n\nThat is all."
        assertEquals("Open the app", PlanCodec.decode(answer)?.objective)
    }

    @Test fun `an unmatched quote in the prose does not swallow the plan`() {
        val answer = "He said \"here it comes: \n$json\n"
        assertEquals("Open the app", PlanCodec.decode(answer)?.objective)
    }

    @Test fun `a stray closing brace in the prose does not hide the plan`() {
        val answer = "A {brief} outline follows } and then:\n$json"
        assertEquals("Open the app", PlanCodec.decode(answer)?.objective)
    }

    @Test fun `an unmatched brace in the prose does not swallow the plan`() {
        val answer = "Here you go { and then:\n$json"
        assertEquals("Open the app", PlanCodec.decode(answer)?.objective)
    }

    @Test fun `prose with no object is not a plan`() {
        assertNull(PlanCodec.decode("Sure! I will open YouTube for you."))
        assertNull(PlanCodec.decode(""))
        assertNull(PlanCodec.decode("```json\nnot json at all\n```"))
    }

    @Test fun `an object that is not a plan is not a plan`() {
        assertNull(PlanCodec.decode("{\"hello\":\"world\"}"))
    }
}
