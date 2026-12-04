package com.omnidev.workspace.domain.engine

/** Recognizes only a bare instruction to resume; extra text may change the task or its scope. */
internal object ResumeCommand {
    private val bare = Regex(
        """(?:(?:continue|resume)(?: (?:now|please))?|كم(?:ّ)?ل(?:ي)?(?: (?:شغل|دلوقتي|كده|يا?لا+|بق[ىي])){0,2})[.!؟?…]*""",
        RegexOption.IGNORE_CASE
    )

    fun matches(input: String): Boolean =
        input.length <= 56 && bare.matches(input.trim().replace(Regex("[ \\t]+"), " "))
}
