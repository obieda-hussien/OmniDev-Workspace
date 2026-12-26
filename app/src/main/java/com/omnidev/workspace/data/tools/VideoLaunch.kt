package com.omnidev.workspace.data.tools

/**
 * What the device did with a video link, said as the device reported it.
 *
 * The `play` action used to answer "Opening <platform> video in the appropriate app…" the moment
 * the intent left the process: before a handler was resolved, and without saying which app got it.
 * When nothing opened, that sentence was still on screen as the record of what happened. The two
 * facts the device can actually give are whether a handler exists for the link and whether starting
 * it threw, so the answer is decided from those two and says only what they support.
 */
object VideoLaunch {

    /** What `detectPlatform` answers when the link matches none of the platforms it knows. */
    const val UNKNOWN_PLATFORM = "Video"

    /** The platform argument a caller passes when it does not care which app opens the link. */
    const val ANY_PLATFORM = "any"

    /**
     * The opening of every handoff sentence. `VideoRequest` reads it to tell an opening that
     * happened from one that was refused, so the two sides share the constant instead of the prose.
     */
    const val HANDOFF_PREFIX = "Sent the "

    /** The app the platform resolved for the link. */
    data class Handler(val packageName: String, val label: String?)

    sealed interface Outcome {
        /** A resolved app was started; [app] is the one the system chose. */
        data class HandedOff(val app: String) : Outcome

        /** Nothing on the device accepts the link, so nothing was opened. */
        data object NoHandler : Outcome

        /** A handler was resolved but starting it threw. */
        data class Failed(val reason: String) : Outcome

        /** The call named a platform and the link is from another one, so nothing was opened. */
        data class Mismatch(val requested: String, val actual: String) : Outcome
    }

    /**
     * The refusal for a call that named a platform the link does not belong to, or null when the
     * call named none or named the right one.
     *
     * The model can pass any URL it likes, so a request for YouTube can arrive as a TikTok link and
     * every step after that is honest about the wrong thing. Deciding this before the device is
     * touched turns it into an error the model can correct instead of a handoff it will report.
     */
    fun mismatch(requested: String?, actualPlatform: String): Outcome.Mismatch? {
        val want = requested?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (want.equals(ANY_PLATFORM, ignoreCase = true)) return null
        // An unrecognised link is not evidence of a different platform; refusing there would block
        // the platforms this file does not know rather than catch a wrong link.
        if (actualPlatform == UNKNOWN_PLATFORM) return null
        return if (samePlatform(want, actualPlatform)) null else Outcome.Mismatch(want, actualPlatform)
    }

    private fun samePlatform(a: String, b: String): Boolean {
        fun words(value: String): Set<String> =
            value.lowercase().split('/', ',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val left = words(a)
        val right = words(b)
        // "twitter", "x" and "twitter/x" all name the same app.
        return left == right || left.intersect(right).isNotEmpty()
    }

    fun decide(platform: String, handler: Handler?, startError: String?): Outcome = when {
        startError != null -> Outcome.Failed("Could not open the $platform link: $startError")
        handler == null -> Outcome.NoHandler
        else -> Outcome.HandedOff(handler.label?.takeIf { it.isNotBlank() } ?: handler.packageName)
    }

    /** The machine-readable class of what happened, for a gate to read instead of the sentence. */
    enum class Kind { OPENED, REFUSED, FAILED }

    fun kindOf(outcome: Outcome): Kind = when (outcome) {
        is Outcome.HandedOff -> Kind.OPENED
        is Outcome.NoHandler -> Kind.REFUSED
        is Outcome.Mismatch -> Kind.REFUSED
        is Outcome.Failed -> Kind.FAILED
    }

    /** What this call reports it did, so no gate has to read [message] to find out. */
    fun facts(platform: String, outcome: Outcome): Map<String, String> = buildMap {
        put(ToolFacts.Video.OUTCOME, kindOf(outcome).name)
        put(ToolFacts.Video.PLATFORM, platform)
        (outcome as? Outcome.HandedOff)?.let { put(ToolFacts.Video.APP, it.app) }
    }

    /** The sentence the tool returns. It reports a handoff, never a promise about playback. */
    fun message(platform: String, outcome: Outcome): String = when (outcome) {
        is Outcome.HandedOff -> "$HANDOFF_PREFIX$platform link to ${outcome.app}."
        Outcome.NoHandler ->
            "Nothing on this device accepted the $platform link, so no video was opened."
        is Outcome.Failed -> outcome.reason
        is Outcome.Mismatch ->
            "You asked to play this on ${outcome.requested}, but the link is a ${outcome.actual} " +
                "link, so nothing was opened. Call play again with a ${outcome.requested} URL, " +
                "or name ${outcome.actual} if that is what you meant."
    }

    fun isError(outcome: Outcome): Boolean = outcome !is Outcome.HandedOff
}
