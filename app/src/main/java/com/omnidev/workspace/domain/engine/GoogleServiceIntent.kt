package com.omnidev.workspace.domain.engine

/** Prefer an available linked service for explicit reads or supported mutations. Does not grant tool access. */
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

    private fun leadingAction(verbs: String) = Regex(
        """(?i)^\s*(?:(?:طب|طيب|ممكن|please)\s+)?(?:$verbs)(?=\s|$)"""
    )
    private val delete = leadingAction("delete|احذف|إحذف|امسح")
    private val driveChange = leadingAction("create|rename|share|trash|move|اعمل|أنشئ|انشئ|غيّر|غير|شارك|انقل")
    private val calendarChange = leadingAction("create|add|اعمل|ضيف|أضف|اضف|أنشئ|انشئ")
    private val contactChange = leadingAction("create|add|update|edit|اعمل|ضيف|أضف|اضف|أنشئ|انشئ|عدّل|عدل")
    private val editorChange = leadingAction("create|append|add|update|اكتب|عدّل|عدل|اعمل|ضيف|أضف|اضف|أنشئ|انشئ")
    private val taskChange = leadingAction("create|add|complete|mark|اعمل|ضيف|أضف|اضف|كمّل|كمل")
    private val slides = Regex("""(?i)\bgoogle[\s_-]+slides\b|عروض\s+جوجل|جوجل\s+سلايدز""")
    private val chatSend = leadingAction("send|ابعت|أرسل|ارسل")
    private val sheets = Regex("""(?i)\bgoogle[\s_-]+sheets\b|جداول\s+جوجل|جوجل\s+شيتس""")
    private val docs = Regex("""(?i)\bgoogle[\s_-]+docs\b|مستند(?:ات)?\s+جوجل|جوجل\s+دوكس""")

    fun preferredTools(objective: String): List<String> {
        if (!read.containsMatchIn(objective)) return buildList {
            if (drive.containsMatchIn(objective) && driveChange.containsMatchIn(objective)) add("google_drive")
            if (calendar.containsMatchIn(objective) && (calendarChange.containsMatchIn(objective) || delete.containsMatchIn(objective))) add("google_calendar")
            if (editorChange.containsMatchIn(objective) && (docs.containsMatchIn(objective) || sheets.containsMatchIn(objective))) add("google_editors")
            if (tasks.containsMatchIn(objective) && (taskChange.containsMatchIn(objective) || delete.containsMatchIn(objective))) add("google_tasks")
            if (contacts.containsMatchIn(objective) && contactChange.containsMatchIn(objective)) add("google_contacts")
            if (forms.containsMatchIn(objective) && calendarChange.containsMatchIn(objective)) add("google_forms_write")
            if (slides.containsMatchIn(objective) && calendarChange.containsMatchIn(objective)) add("google_slides_write")
            if (chat.containsMatchIn(objective) && chatSend.containsMatchIn(objective)) add("google_chat_send")
        }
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
