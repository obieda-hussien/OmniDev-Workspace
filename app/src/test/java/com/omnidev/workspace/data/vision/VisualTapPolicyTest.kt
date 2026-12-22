package com.omnidev.workspace.data.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tap on what the model saw must land where it measured, or be refused with a reason.
 *
 * These are the rules that decide it; the gesture itself is the caller's.
 */
class VisualTapPolicyTest {

    private fun frame(
        id: Long = 7L,
        packageName: String? = "com.whatsapp",
        capturedAtMs: Long = 1_000L,
        screenWidth: Int = 720,
        screenHeight: Int = 1640
    ) = VisualFrameRegistry.Frame(
        id = id,
        packageName = packageName,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        imageWidth = 449,
        imageHeight = 1024,
        capturedAtMs = capturedAtMs
    )

    private fun refused(verdict: VisualTapPolicy.Verdict): String {
        assertTrue("expected a refusal, got $verdict", verdict is VisualTapPolicy.Verdict.Refused)
        return (verdict as VisualTapPolicy.Verdict.Refused).reason
    }

    @Test
    fun aNormalizedPointMapsToTheScreenPixelItDescribes() {
        val verdict = VisualTapPolicy.target(frame(), 7L, "com.whatsapp", 1_500L, 0.5f, 0.25f)
        val target = verdict as VisualTapPolicy.Verdict.Target
        assertEquals(360f, target.x, 0.01f)
        assertEquals(410f, target.y, 0.01f)
    }

    @Test
    fun theBottomRightCornerStaysOnScreen() {
        val target = VisualTapPolicy.target(frame(), 7L, "com.whatsapp", 1_500L, 1f, 1f) as VisualTapPolicy.Verdict.Target
        assertEquals(719f, target.x, 0.01f)
        assertEquals(1639f, target.y, 0.01f)
    }

    @Test
    fun withoutAScreenshotNothingIsTapped() {
        val reason = refused(VisualTapPolicy.target(null, null, "com.whatsapp", 1_500L, 0.5f, 0.5f))
        assertTrue(reason, reason.contains("no screenshot"))
    }

    @Test
    fun aTapWithoutAFrameIdIsRefused() {
        // The frame id is the only evidence the tap is against the frame the model was given; a call that
        // names none is refused even when the latest frame is fresh and from the same app.
        val reason = refused(VisualTapPolicy.target(frame(), null, "com.whatsapp", 1_500L, 0.5f, 0.5f))
        assertTrue(reason, reason.contains("frame id"))
    }

    @Test
    fun aFrameTheModelDidNotLookAtIsRefused() {
        val reason = refused(VisualTapPolicy.target(frame(id = 7L), 3L, "com.whatsapp", 1_500L, 0.5f, 0.5f))
        assertTrue(reason, reason.contains("frame 3") && reason.contains("frame 7"))
    }

    @Test
    fun anOldScreenshotIsRefused() {
        val reason = refused(
            VisualTapPolicy.target(frame(capturedAtMs = 1_000L), 7L, "com.whatsapp", 1_000L + VisualTapPolicy.MAX_AGE_MS + 1, 0.5f, 0.5f)
        )
        assertTrue(reason, reason.contains("old"))
    }

    @Test
    fun aDifferentForegroundAppIsRefusedAndBothAppsAreNamed() {
        val reason = refused(VisualTapPolicy.target(frame(packageName = "com.whatsapp"), 7L, "com.android.chrome", 1_500L, 0.5f, 0.5f))
        assertTrue(reason, reason.contains("com.whatsapp") && reason.contains("com.android.chrome"))
    }

    @Test
    fun anUnknownForegroundPackageDoesNotRefuseTheTap() {
        // The assistant's own overlay can leave the package unknown; that is not a screen change.
        val verdict = VisualTapPolicy.target(frame(), 7L, null, 1_500L, 0.5f, 0.5f)
        assertTrue(verdict is VisualTapPolicy.Verdict.Target)
    }

    @Test
    fun coordinatesOutsideTheNormalizedRangeAreRefused() {
        listOf(1.2f to 0.5f, -0.1f to 0.5f, Float.NaN to 0.5f, 0.5f to 1.01f).forEach { (x, y) ->
            val reason = refused(VisualTapPolicy.target(frame(), 7L, "com.whatsapp", 1_500L, x, y))
            assertTrue("$x,$y: $reason", reason.contains("between 0 and 1"))
        }
        val missing = refused(VisualTapPolicy.target(frame(), 7L, "com.whatsapp", 1_500L, null, 0.5f))
        assertTrue(missing, missing.contains("between 0 and 1"))
    }

    @Test
    fun aFrameWithoutAScreenSizeIsRefused() {
        val reason = refused(VisualTapPolicy.target(frame(screenWidth = 0, screenHeight = 0), 7L, "com.whatsapp", 1_500L, 0.5f, 0.5f))
        assertTrue(reason, reason.contains("no usable screen size"))
    }

    @Test
    fun everyCaptureGetsItsOwnFrameId() {
        VisualFrameRegistry.clear()
        val first = VisualFrameRegistry.record("com.whatsapp", 720, 1640, 449, 1024, 1_000L)
        val second = VisualFrameRegistry.record("com.whatsapp", 720, 1640, 449, 1024, 2_000L)
        assertTrue(second.id > first.id)
        assertEquals(second, VisualFrameRegistry.latest())
        // The older frame is no longer the latest, so a tap that names it is refused.
        val reason = refused(VisualTapPolicy.target(VisualFrameRegistry.latest(), first.id, "com.whatsapp", 2_500L, 0.5f, 0.5f))
        assertTrue(reason, reason.contains("frame ${first.id}"))
    }
}
