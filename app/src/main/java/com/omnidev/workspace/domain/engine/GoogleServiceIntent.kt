package com.omnidev.workspace.domain.engine

/** Prefer an available linked service for explicit reads. Does not grant tool access. */
internal object GoogleServiceIntent {
    private val drive = Regex("""(?i)\bgoogle[\s_-]+drive\b|درايف|دريف""")
    private val calendar = Regex("""(?i)\bgoogle[\s_-]+calendar\b|تقويم\s+جوجل|كالندر\s+جوجل""")
    private val tasks = Regex("""(?i)\bgoogle[\s_-]+tasks\b|مهام\s+جوجل""")
    private val contacts = Regex("""(?i)\bgoogle[\s_-]+contacts\b|جهات(?:\s+اتصال)?\s+جوجل""")
    private val editors = Regex("""(?i)\bgoogle[\s_-]+(?:docs|sheets|slides)\b|(?:مستندات|جداول|عروض)\s+جوجل""")
    private val forms = Regex("""(?i)\bgoogle[\s_-]+forms\b|نماذج\s+جوجل""")
    private val youtube = Regex("""(?i)(?:my|own|our)\s+(?:youtube\s+channel|channel\s+on\s+youtube)|قنات[يى]\s+(?:على|في)\s+(?:youtube|يوتيوب)""")
    private val chat = Regex("""(?i)\bgoogle[\s_-]+chat\b|شات\s+جوجل""")
    private val read = Regex(
        """(?i)^\s*(?:(?:طب|طيب|ممكن|please)\s+)?(?:ابحث|دور|فتش|شوف|اقرا|اقرأ|هات|اعرض|search|list|find|read|show|what(?:'s| is) on my)(?=\s|$)"""
    )

    fun preferredTools(objective: String): List<String> {
        if (!read.containsMatchIn(objective)) return emptyList()
        return buildList {
            if (drive.containsMatchIn(objective)) add("google_drive")
            if (calendar.containsMatchIn(objective)) add("google_calendar")
            if (tasks.containsMatchIn(objective)) add("google_tasks")
            if (contacts.containsMatchIn(objective)) add("google_contacts")
            if (editors.containsMatchIn(objective)) add("google_editors")
            if (forms.containsMatchIn(objective)) add("google_forms")
            if (youtube.containsMatchIn(objective)) add("google_youtube")
            if (chat.containsMatchIn(objective)) add("google_chat")
        }
    }
}
