package com.omnidev.workspace.domain.autopilot

internal data class NotificationWatchRule(
    val packageName: String,
    val conversationKey: String,
    val startedAtMs: Long,
    val lastMatchedAtMs: Long = 0,
    val matchedCount: Int = 0
)

/** Pure owner-bound matching. Message bodies, aliases and sender names never enter this policy. */
internal object NotificationWatchPolicy {
    /** On time for a phone that is awake; anything slower is recorded as late, not dropped. */
    const val ON_TIME_MS = 120_000L

    /** Default acceptance window, used when a caller has no stored setting to hand. */
    const val DEFAULT_MAX_EVENT_AGE_MS = 15 * 60_000L
    private val allowedPackages = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.facebook.orca"
    )
    private val digestPattern = Regex("[a-f0-9]{64}")

    fun acceptsCandidate(packageName: String, shortcutId: String?, directMessage: Boolean): Boolean =
        directMessage && packageName in allowedPackages && !shortcutId.isNullOrBlank() &&
            shortcutId.length <= 512 && shortcutId.none { it.isISOControl() }

    /** A persisted timestamp watermark rejects reposts and out-of-order delivery after restart. */
    fun match(
        rule: NotificationWatchRule,
        packageName: String,
        conversationKey: String,
        messageAtMs: Long,
        nowMs: Long,
        maxEventAgeMs: Long = DEFAULT_MAX_EVENT_AGE_MS,
    ): NotificationWatchRule? {
        if (packageName !in allowedPackages || packageName != rule.packageName ||
            conversationKey != rule.conversationKey || !digestPattern.matches(conversationKey) ||
            rule.startedAtMs <= 0 || rule.lastMatchedAtMs < 0 ||
            rule.matchedCount < 0 || messageAtMs <= 0 || nowMs < messageAtMs ||
            nowMs - messageAtMs > maxEventAgeMs ||
            messageAtMs <= maxOf(rule.startedAtMs, rule.lastMatchedAtMs)
        ) return null
        return rule.copy(
            lastMatchedAtMs = messageAtMs,
            matchedCount = if (rule.matchedCount == Int.MAX_VALUE) Int.MAX_VALUE else rule.matchedCount + 1
        )
    }

    /**
     * How late the event was beyond on-time delivery, or 0 when it arrived on time. A dozing phone
     * is the normal case, so lateness is recorded and judged rather than silently discarded.
     */
    fun latenessMs(messageAtMs: Long, nowMs: Long): Long {
        if (messageAtMs <= 0 || nowMs < messageAtMs) return 0
        return (nowMs - messageAtMs - ON_TIME_MS).coerceAtLeast(0)
    }
}
