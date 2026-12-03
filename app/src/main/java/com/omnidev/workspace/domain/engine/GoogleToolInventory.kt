package com.omnidev.workspace.domain.engine

import java.util.Locale

/** Read-only inventory intent; neither a request to inspect account data nor a tool grant. */
internal object GoogleToolInventory {
    private val groups = linkedMapOf(
        "Gmail" to listOf("gmail"),
        "Tasks" to listOf("google_tasks"),
        "Contacts" to listOf("google_contacts"),
        "Drive" to listOf("google_drive"),
        "Calendar" to listOf("google_calendar"),
        "Docs / Sheets" to listOf("google_editors"),
        "Slides" to listOf("google_slides_write"),
        "Forms" to listOf("google_forms", "google_forms_write"),
        "YouTube" to listOf("google_youtube"),
        "Chat" to listOf("google_chat", "google_chat_send")
    )
    private const val GOOGLE = "(?:جوجل|غوغل|google)"
    private val services = mapOf(
        "gmail" to "Gmail", "email" to "Gmail", "mail" to "Gmail", "الايميل" to "Gmail", "ايميل" to "Gmail", "جيميل" to "Gmail",
        "tasks" to "Tasks", "التاسكس" to "Tasks", "تاسكس" to "Tasks", "المهام" to "Tasks", "مهام" to "Tasks",
        "contacts" to "Contacts", "جهات الاتصال" to "Contacts", "جهات اتصال" to "Contacts",
        "drive" to "Drive", "درايف" to "Drive", "دريف" to "Drive",
        "calendar" to "Calendar", "التقويم" to "Calendar", "كالندر" to "Calendar",
        "docs" to "Docs / Sheets", "sheets" to "Docs / Sheets", "دوكس" to "Docs / Sheets", "شيتس" to "Docs / Sheets",
        "slides" to "Slides", "سلايدز" to "Slides", "forms" to "Forms", "فورمز" to "Forms",
        "youtube" to "YouTube", "يوتيوب" to "YouTube", "chat" to "Chat", "شات" to "Chat"
    )
    private val inventoryPrefix = Regex(
        """(?:(?:شوف(?: كده)?|اعرض|ايه?|ايه? هي) )?(?:ادواتك|ادوات|الادوات)(?: الجديده| الجديده? بتاعه| بتاعه| بتاعتك)? (?:تبع )?$GOOGLE(?: (.+))?"""
    )
    private val broadArabic = Regex("""(?:و ?)?(?:ايه? تاني عندك|عندك ايه? تاني) (?:تبع|من) $GOOGLE""")
    private val broadEnglish = Regex("""(?:what (?:other )?$GOOGLE tools do you have|(?:show|list) (?:your |all )?$GOOGLE tools)""")
    private val namedFollowup = Regex("""(?:طب|طيب|what about|how about)(?: و)? (.+)""")
    private val retry = Regex("""(?:يعم )?(?:دور(?: تاني)?|ابحث تاني|check again|look again)(?: و بطل غباء)?""")
    private val greeting = Regex("""^(?:عا+ش|شطور)(?: شطور)?[،,]? +""")
    private val serviceSeparator = Regex("""(?:\s+و\s*|\s+and\s+|\s*[,،]\s*)""")
    private val arabic = Regex("[\u0600-\u06FF]")
    private fun normalize(text: String) = text.trim().lowercase(Locale.ROOT)
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
        .replace(Regex("""[؟?!.]+$"""), "").replace(Regex("""\s+"""), " ").trim()
    internal data class Request(val services: Set<String>?, val isArabic: Boolean)
    private fun requestedGroups(value: String): Set<String>? {
        val names = value.split(serviceSeparator).map { it.trim().removePrefix("google ").removePrefix("جوجل ") }
        return names.map { services[it] ?: return null }.toSet()
    }
    private fun direct(input: String): Request? {
        val text = normalize(input).replaceFirst(greeting, "")
        val ar = arabic.containsMatchIn(text)
        if (broadArabic.matches(text) || broadEnglish.matches(text)) return Request(null, ar)
        inventoryPrefix.matchEntire(text)?.let {
            val rest = it.groupValues[1]
            return Request(if (rest.isBlank()) null else requestedGroups(rest) ?: return null, ar)
        }
        namedFollowup.matchEntire(text)?.let {
            return Request(requestedGroups(it.groupValues[1]) ?: return null, ar)
        }
        return null
    }

    /** History is chronologically ordered raw user text; only skip adjacent, explicit lookup retries. */
    fun request(input: String, history: List<String>): Request? {
        if (input.length > 300) return null
        direct(input)?.let { return it }
        if (!retry.matches(normalize(input))) return null
        val target = history.asReversed().take(5).firstOrNull { !retry.matches(normalize(it)) } ?: return null
        if (target.length > 300) return null
        return direct(target)?.copy(isArabic = arabic.containsMatchIn(input))
    }

    fun available(request: Request, permittedNames: Collection<String>): List<String> =
        groups.filterKeys { request.services == null || it in request.services }.values.flatten().filter { it in permittedNames }

    fun reply(request: Request, permittedNames: Collection<String>): String {
        val names = available(request, permittedNames)
        if (names.isEmpty()) return if (request.isArabic) "مفيش أدوات مطابقة متاحة في الجلسة دي."
            else "No matching Google tools are available in this session."
        val lines = groups.mapNotNull { (service, toolNames) ->
            val tools = toolNames.filter { it in names }.joinToString(", ") { "`$it`" }
            if (tools.isEmpty()) null else "- $service: $tools"
        }
        return if (request.isArabic) "دي أدوات Google المسموح بيها في الجلسة دي:\n${lines.joinToString("\n")}\n\nده جرد للأدوات، مش تأكيد إن الحساب مربوط أو إن صلاحياته اتفحصت."
        else "Google tools available in this session:\n${lines.joinToString("\n")}\n\nAccount connection and granted scopes were not checked."
    }
}
