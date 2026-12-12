package com.omnidev.workspace.domain.engine

/**
 * Keeps a run from publishing an action it never performed.
 *
 * When no tool call succeeded, an answer that says it will open something, that something is
 * ready, or that the job is done is a fabrication: the user reads it as completed work. Such an
 * answer is replaced with a plain statement of what actually happened and where the work can run.
 */
internal object ChatActionClaimGuard {
    private val promise = Regex(
        """(?i)\b(?:i(?:'ll| will| am going to| am about to)|let me|i'm going to)\b[^.!?\n]{0,90}\b""" +
            """(?:open|launch|play|search|find|look\s+up|download|install|send|create|start|summari[sz]e|fetch|""" +
            """control|run)\b|""" +
            """(?:سأ|هفتح|هشغل|هبدأ|هبحث|هجيب|هحمل|هبعت|هعمل|هفتحلك)"""
    )
    private val success = Regex(
        """(?i)\b(?:is|are|will be|should be)\s+(?:now\s+)?ready\b|""" +
            """\bin\s+(?:just\s+)?(?:a\s+few|a\s+couple\s+of|\d+)\s+(?:seconds|moments|minutes)\b|""" +
            """\b(?:i(?:'ve| have)|we(?:'ve| have))\s+(?:opened|launched|played|created|sent|downloaded|installed|completed|finished|saved)\b|""" +
            """\byour\b[^.\n]{0,40}\b(?:has|have)\s+been\s+(?:opened|launched|created|sent|downloaded|installed|saved|completed)\b|""" +
            """\bit(?:'s| is) done\b|\ball done\b|\btask complete\b|""" +
            """(?:تم|خلصت|خلص)\s*(?:ال)?(?:فتح|تشغيل|إنشاء|انشاء|ارسال|إرسال|تحميل|كل\s+حاجة)"""
    )

    /** True when [text] claims work was done or will be done rather than describing what is known. */
    fun claimsAction(text: String): Boolean {
        if (text.isBlank()) return false
        return promise.containsMatchIn(text) || success.containsMatchIn(text)
    }

    /** What the user is told instead of a claim that nothing backs. */
    fun honest(canEscalate: Boolean): String =
        if (canEscalate) {
            "I haven't done that. Nothing ran on your phone: chat here can read and search, " +
                "but it can't open apps or play a video. I can hand this to Agent mode, which does " +
                "open apps on your device."
        } else {
            "I haven't done that, and I shouldn't have said I would. Nothing ran on your phone. " +
                "Opening apps needs Agent mode, which this build does not include."
        }
}
