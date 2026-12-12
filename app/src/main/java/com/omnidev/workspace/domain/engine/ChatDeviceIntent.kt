package com.omnidev.workspace.domain.engine

/**
 * Requests that need the phone itself: opening an app, playing media, tapping a screen, reading
 * the notification shade. Chat has no device tool, so answering one of these in prose produces a
 * promise with nothing behind it. These requests belong to Agent mode, where the device tools are.
 */
internal object ChatDeviceIntent {
    private val phoneControl = Regex(
        """(?i)\b(?:control|use|drive|operate)\s+(?:my|the)\s+(?:phone|device|mobile|screen)\b|""" +
            """\b(?:on|from)\s+my\s+phone\b|""" +
            """(?:تحكم|اتحكم|استخدم|شغل)\s+(?:في\s+)?(?:تليفوني|موبايلي|جهازي|الجهاز|الشاشة)"""
    )
    private val appAction = Regex(
        """(?i)\b(?:open|launch|start|play|install|uninstall|download|tap|click|scroll|screenshot)\s+""" +
            """(?:the\s+|my\s+|an?\s+)?(?:youtube|whatsapp|telegram|instagram|facebook|tiktok|app|app|video|song|""" +
            """playlist|settings|notification[s]?|screen|chrome|browser)\b|""" +
            """(?:افتح|تفتح|شغل|تشغل|نزل|حمل|اضغط|اسحب|اقفل)\s+(?:ال|ال)?(?:يوتيوب|واتساب|تليجرام|انستجرام|تيك توك|""" +
            """تطبيق|فيديو|اغنية|أغنية|اعدادات|إعدادات|اشعارات|إشعارات|شاشة|كروم)"""
    )
    private val informational = Regex(
        """(?i)^\s*(?:how\s+(?:do|can|to|would|should)|what\s+is|explain|why)\b|""" +
            """^\s*(?:ازاي|إزاي|كيف|اشرح|ليه)\b|""" +
            """\b(?:don't|do not|without)\s+(?:open|launch|control)\b|(?:متفتحش|ماتفتحش|من غير ما)"""
    )

    /** True when the request asks the assistant to act on the phone, not to explain how to. */
    fun needsDevice(text: String): Boolean {
        if (text.isBlank() || informational.containsMatchIn(text)) return false
        if (phoneControl.containsMatchIn(text) || appAction.containsMatchIn(text)) return true
        return DeviceWorkflow.youtubeSearch(text) || DeviceWorkflow.youtubeLaunch(text) ||
            DeviceWorkflow.captureRequested(text) || DeviceWorkflow.notificationsFirst(text) ||
            DeviceWorkflow.needsAlarm(text) || SpotifyPlayback.requested(text) != null
    }

    /** Chat can only read, search and write files; anything on the device needs execution mode. */
    fun chatCanAct(): Boolean = false

    /** What the user is told when this build can hand the request to Agent mode. */
    fun reason(): String =
        "This one needs the phone itself, and Chat cannot open apps or play anything. " +
            "Agent mode has the device tools and will do it instead of describing it."

    /** What the user is told when this build has no execution mode at all. */
    fun unavailable(): String =
        "This one needs the phone itself, and this build cannot open apps or play anything from chat. " +
            "I am not going to claim otherwise."
}
