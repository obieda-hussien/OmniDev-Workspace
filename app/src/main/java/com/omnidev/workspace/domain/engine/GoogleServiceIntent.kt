package com.omnidev.workspace.domain.engine

/** Prefer an available linked service for explicit reads. Does not grant tool access. */
internal object GoogleServiceIntent {
    private val drive = Regex("""(?i)\bgoogle[\s_-]+drive\b|درايف|دريف""")
    private val calendar = Regex("""(?i)\bgoogle[\s_-]+calendar\b|تقويم\s+جوجل|كالندر\s+جوجل""")
    private val read = Regex(
        """(?i)^\s*(?:(?:طب|طيب|ممكن|please)\s+)?(?:ابحث|دور|فتش|شوف|اقرا|اقرأ|هات|اعرض|search|list|find|read|show|what(?:'s| is) on my)(?=\s|$)"""
    )

    fun preferredTools(objective: String): List<String> {
        if (!read.containsMatchIn(objective)) return emptyList()
        return buildList {
            if (drive.containsMatchIn(objective)) add("google_drive")
            if (calendar.containsMatchIn(objective)) add("google_calendar")
        }
    }
}
