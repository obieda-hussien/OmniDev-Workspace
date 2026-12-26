package com.omnidev.workspace.data.tools

/**
 * The keys a tool uses to report what it did in a form the engine can read.
 *
 * A tool's [ToolExecutionResult.output] is written for the model: it may be reworded whenever the
 * wording can be improved. Anything a gate decides on must not live in that sentence, so the facts
 * travel beside it. Both sides import these constants, so a rename is a compile error rather than a
 * silent absence - and an absent key means "this result did not say", never "nothing happened".
 */
object ToolFacts {

    object Video {
        /** One of [com.omnidev.workspace.data.tools.VideoLaunch.Kind]. */
        const val OUTCOME = "video.outcome"

        /** The platform the link belongs to, as detected from the URL. */
        const val PLATFORM = "video.platform"

        /** The app the system resolved for the link, present only when one was handed the link. */
        const val APP = "video.app"
    }
}
