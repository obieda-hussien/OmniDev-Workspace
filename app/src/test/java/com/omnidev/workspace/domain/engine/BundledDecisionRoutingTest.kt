package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledDecisionRoutingTest {
    @Test fun inspectionRequiresAnArtifactAsItsSubject() {
        assertEquals(OmniMode.CHAT, IntentClassifier.classify("Check my understanding of Bluetooth: does it use radio waves?"))
        assertEquals(OmniMode.CHAT, IntentClassifier.classify("Review my explanation of Bluetooth; is the wording clear?"))
        assertEquals(OmniMode.AGENT, IntentClassifier.classify("Inspect my current APK"))
    }

    @Test fun incompatibleVocabularyDisablesInspection() {
        val prompt = "Inspect the GitHub repository branch and git status"
        assertTrue(BundledDecisionModels.vocabularyMatches("same", "same", "same"))
        for ((decision, refusal) in listOf("other" to "same", "same" to "other")) {
            val compatible = BundledDecisionModels.vocabularyMatches("same", decision, refusal)
            assertFalse(BundledDecisionModels.supportsInspection(prompt, compatible))
        }
        assertTrue(BundledDecisionModels.supportsInspection(prompt))
    }

    @Test fun inspectionUsesPackagedWeightsOnTheAutoPath() {
        for (prompt in listOf("Inspect the GitHub repository branch and git status", "افحص git status والـ branch")) {
            val baseline = IntentClassifier.scoreModes(prompt)
            assertTrue(baseline.agent < 0.48f || baseline.agent < baseline.chat + 0.03f)
            assertTrue(BundledDecisionModels.supportsInspection(prompt))
            assertEquals(OmniMode.AGENT, IntentClassifier.classify(prompt))
        }
    }

    @Test fun unrelatedAndOversizeInputsKeepTheFallback() {
        for (prompt in listOf("Check the weather tomorrow", "شوف الطقس بكرة", "Inspect " + "x".repeat(2048))) {
            assertFalse(BundledDecisionModels.supportsInspection(prompt))
            assertEquals(OmniMode.CHAT, IntentClassifier.classify(prompt))
        }
        assertFalse(BundledDecisionModels.supportsInspection("\uFDFA".repeat(180)))
        assertEquals(OmniMode.CHAT, IntentClassifier.classify("What is a GitHub repository?"))
    }

    @Test fun followUpDependsOnTheReferencedUserTurn() {
        val technical = "Inspect the GitHub repository branch and git status"
        val unrelated = "Check the weather tomorrow"
        for (followUp in listOf("check it", "افحصها")) {
            assertEquals(OmniMode.AGENT, IntentClassifier.classify(followUp, technical))
            assertEquals(OmniMode.CHAT, IntentClassifier.classify(followUp, unrelated))
            assertEquals(OmniMode.CHAT, IntentClassifier.classify(followUp))
        }
        assertEquals(OmniMode.CHAT, IntentClassifier.classify("thanks", technical))
    }

    @Test fun readsEvidencePastTheOriginalWindow() {
        val prompt = "Inspect " + "zz ".repeat(9000) + "the GitHub repository branch and git status"
        assertTrue(BundledDecisionModels.supportsInspection(prompt))
        assertFalse(BundledDecisionModels.supportsInspection(prompt + "z".repeat(BundledDecisionModels.MAX_CONTEXT_CHARS)))
    }
}
