package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledDecisionRoutingTest {
    @Test fun contractAdviceRecoversExplicitInspections() {
        for (request in listOf(
            "شوف سجل تجميع الموديول في Gradle",
            "افحص سبب فشل تجميع التطبيق في Gradle",
            "راجع git index بعد نقل الملفات للفرع",
            "افحص تغيرات git قبل تسجيل الكوميت"
        )) {
            assertTrue(request, BundledDecisionModels.supportsInspection(request))
            assertEquals(request, OmniMode.AGENT, IntentClassifier.classify(request))
        }
    }

    @Test fun everydayQuestionsAndIllustrationsStayInChat() {
        for (request in listOf(
            "شوف سعر السماعة المستعملة قبل ما أشتريها",
            "check the build quality of this portable chair",
            "Explain what it means for a workspace to be on a Git ref without checking mine.",
            "ورّيني detached HEAD بيبان إزاي من ناتج وهمي، وسيب الريبو بتاعي."
        )) {
            assertFalse(request, BundledDecisionModels.supportsInspection(request))
            assertEquals(request, OmniMode.CHAT, IntentClassifier.classify(request))
        }
    }

    @Test fun directReadsRemainDistinctFromIllustrations() {
        for (request in listOf(
            "Read my phone's kernel version without changing anything.",
            "هات إصدار الكيرنل من الموبايل من غير ما تغيّر حاجة.",
            "Inspect the saved CI run log and tell me whether the cache was reused.",
            "راجع تقرير الاعتماديات عادي، لكن ما تغيّرش ولا نسخة."
        )) assertEquals(request, OmniMode.AGENT, IntentClassifier.classify(request))
        for (example in listOf(
            "Explain what build flavors are using a sample configuration rather than my project's.",
            "Use an invented build report to explain a debug signature, and do not read mine.",
            "Read this hypothetical sentence aloud: the build log is empty.",
            "يعني إيه «افحص لوج البناء» في المثال ده؟ متنفذوش."
        )) assertEquals(example, OmniMode.CHAT, IntentClassifier.classify(example))
    }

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

    @Test fun explanationDoesNotSwallowExecutableWork() {
        assertEquals("Explain why the tests fail without opening the browser, then fix the Kotlin test.",
            OmniMode.AGENT, IntentClassifier.classify("Explain why the tests fail without opening the browser, then fix the Kotlin test."))
    }

    @Test fun inventedScenariosNeverBecomeDirectReads() {
        for (example in listOf(
            "Read this build output in an invented scenario.",
            "Read the CI logs as if the cache had been poisoned."
        )) assertEquals(example, OmniMode.CHAT, IntentClassifier.classify(example))
        assertEquals("Read my build logs", OmniMode.AGENT, IntentClassifier.classify("Read my build logs"))
    }
}
