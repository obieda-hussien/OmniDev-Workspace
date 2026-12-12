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
        // Looking something up on YouTube is research and stays in chat; opening or playing it is
        // the phone. Only a real device action is routed away from chat.
        return DeviceWorkflow.youtubeLaunch(text) ||
            DeviceWorkflow.captureRequested(text) || DeviceWorkflow.notificationsFirst(text) ||
            DeviceWorkflow.needsAlarm(text) || SpotifyPlayback.requested(text) != null
    }

    /** Chat can only read, search and write files; anything on the device needs execution mode. */
    fun chatCanAct(): Boolean = false

    /**
     * The hand-off, worded as the next normal step: this needs the phone, and Agent mode is where
     * the phone is available. It is not an error and must not read like one.
     */
    fun reason(): String =
        "This one needs the phone itself, so I'll hand it to Agent mode, which opens apps and plays " +
            "things on your device."

    /** What the user is told when this build has no Agent mode to hand the request to. */
    fun unavailable(): String =
        "Opening apps and playing things needs Agent mode, and this build does not include it. " +
            "From chat I can read, search and answer, and that is all I will claim."
}
