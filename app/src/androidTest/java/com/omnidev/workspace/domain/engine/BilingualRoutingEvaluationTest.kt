package com.omnidev.workspace.domain.engine

import android.os.Build
import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.Bundle
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BilingualRoutingEvaluationTest {
    @Test fun reportHeldOutInspectionAccuracyAndDeviceCost() {
        val cases = mapOf(
            "ar" to listOf(
                "افحص سجل البناء وحدد أول اختبار وقع" to true,
                "راجع نتيجة git status في الفرع الحالي" to true,
                "قول لي حالة اتصال ADB بالموبايل" to true,
                "افحص ضغط الدم المكتوب في التقرير" to false,
                "رتب لي مواعيد مذاكرة يوم الخميس" to false,
                "يعني إيه كلمة مستودع في العربي؟" to false
            ),
            "en" to listOf(
                "Inspect the Gradle build log for the first failed test" to true,
                "Check the current branch and git status for this checkout" to true,
                "Inspect the connected Android device using ADB status" to true,
                "Check whether the bakery opens tomorrow morning" to false,
                "Explain what a repository is for a school class" to false,
                "Review the goals from yesterday's football match" to false
            )
        )
        val beforeKb = Debug.getPss()
        val coldStart = SystemClock.elapsedRealtimeNanos()
        val coldPrediction = BundledDecisionModels.supportsInspection(cases.getValue("en").first().first)
        val coldLoadMs = (SystemClock.elapsedRealtimeNanos() - coldStart) / 1_000_000.0
        val accuracy = cases.mapValues { (lang, prompts) ->
            prompts.withIndex().count { (index, example) ->
                val (prompt, expected) = example
                val prediction = if (lang == "en" && index == 0) coldPrediction
                    else BundledDecisionModels.supportsInspection(prompt)
                prediction == expected
            }
        }
        assertTrue(accuracy.getValue("en") > cases.getValue("en").count { !it.second })
        val timings = List(20) {
            cases.values.flatten().map { (prompt, _) ->
                val start = SystemClock.elapsedRealtimeNanos()
                BundledDecisionModels.supportsInspection(prompt)
                SystemClock.elapsedRealtimeNanos() - start
            }
        }.flatten().sorted()
        val afterKb = Debug.getPss()
        val metrics = "device=${Build.MODEL} api=${Build.VERSION.SDK_INT} " +
            "accuracy=${accuracy.map { (lang, correct) -> "$lang:$correct/${cases.getValue(lang).size}" }} " +
            "load_ms=$coldLoadMs p50_ms=${timings[timings.size / 2] / 1_000_000.0} " +
            "p95_ms=${timings[(timings.size * 95 + 99) / 100 - 1] / 1_000_000.0} " +
            "process_pss_before_kb=$beforeKb process_pss_after_kb=$afterKb"
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "\n$metrics\n") })
    }
}
