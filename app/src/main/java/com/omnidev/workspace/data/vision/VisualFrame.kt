package com.omnidev.workspace.data.vision

import java.util.concurrent.atomic.AtomicLong

/**
 * The screenshot the model was last given, plus the numbers it needs to point at what it saw.
 *
 * The frame id is deliberately separate from [com.omnidev.workspace.data.accessibility.AccessibilityStateManager]'s
 * snapshot generation: that generation also moves when Omni's own overlay appears or hides, and a
 * counter that moved for our own window would refuse a tap the user just asked for. A frame changes
 * only when a new screenshot is taken, and a tap is refused when the foreground app has changed or
 * the frame has aged out.
 */
object VisualFrameRegistry {

    data class Frame(
        val id: Long,
        val packageName: String?,
        val screenWidth: Int,
        val screenHeight: Int,
        val imageWidth: Int,
        val imageHeight: Int,
        val capturedAtMs: Long
    )

    private val counter = AtomicLong(0L)

    @Volatile
    private var latest: Frame? = null

    /** Records a new frame and returns it, so the caller can report its id to the model. */
    fun record(
        packageName: String?,
        screenWidth: Int,
        screenHeight: Int,
        imageWidth: Int,
        imageHeight: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Frame {
        val frame = Frame(counter.incrementAndGet(), packageName, screenWidth, screenHeight, imageWidth, imageHeight, nowMs)
        latest = frame
        return frame
    }

    fun latest(): Frame? = latest

    fun clear() { latest = null }
}

/**
 * Turns a normalized point from the model into a screen coordinate, or refuses and says why.
 *
 * Pure on purpose: the refusal rules are the part worth proving without a device, and the caller
 * owns the gesture. Coordinates are normalized (0..1) rather than pixels because providers resize
 * images internally, so a pixel the model reads off the image it saw is not a pixel on the screen.
 */
object VisualTapPolicy {

    /** A screenshot older than this is no longer evidence of what is on screen now. */
    const val MAX_AGE_MS = 60_000L

    sealed interface Verdict {
        data class Target(val x: Float, val y: Float) : Verdict
        data class Refused(val reason: String) : Verdict
    }

    fun target(
        frame: VisualFrameRegistry.Frame?,
        expectedFrameId: Long?,
        currentPackage: String?,
        nowMs: Long,
        x: Float?,
        y: Float?
    ): Verdict {
        if (frame == null) return Verdict.Refused("no screenshot has been taken in this session")
        if (frame.screenWidth <= 0 || frame.screenHeight <= 0) {
            return Verdict.Refused("the screenshot carries no usable screen size")
        }
        if (expectedFrameId == null) {
            return Verdict.Refused("no frame id was named, so there is no proof the tap is against the frame the model saw")
        }
        if (expectedFrameId != frame.id) {
            return Verdict.Refused("frame $expectedFrameId is not the frame the model was given; frame ${frame.id} is the latest")
        }
        val age = nowMs - frame.capturedAtMs
        if (age > MAX_AGE_MS) {
            return Verdict.Refused("the screenshot is ${age / 1000}s old")
        }
        if (!currentPackage.isNullOrBlank() && !frame.packageName.isNullOrBlank() && currentPackage != frame.packageName) {
            return Verdict.Refused("the foreground app changed from ${frame.packageName} to $currentPackage after the screenshot")
        }
        if (x == null || y == null || x.isNaN() || y.isNaN() || x !in 0f..1f || y !in 0f..1f) {
            return Verdict.Refused("x and y must both be between 0 and 1")
        }
        val px = (x * frame.screenWidth).coerceIn(0f, (frame.screenWidth - 1).toFloat())
        val py = (y * frame.screenHeight).coerceIn(0f, (frame.screenHeight - 1).toFloat())
        return Verdict.Target(px, py)
    }
}
