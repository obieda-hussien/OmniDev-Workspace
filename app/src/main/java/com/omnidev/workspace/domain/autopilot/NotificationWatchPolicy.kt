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
    private const val MAX_EVENT_AGE_MS = 120_000L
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
        nowMs: Long
    ): NotificationWatchRule? {
        if (packageName !in allowedPackages || packageName != rule.packageName ||
            conversationKey != rule.conversationKey || !digestPattern.matches(conversationKey) ||
            rule.startedAtMs <= 0 || rule.lastMatchedAtMs < 0 ||
            rule.matchedCount < 0 || messageAtMs <= 0 || nowMs < messageAtMs ||
            nowMs - messageAtMs > MAX_EVENT_AGE_MS ||
            messageAtMs <= maxOf(rule.startedAtMs, rule.lastMatchedAtMs)
        ) return null
        return rule.copy(
            lastMatchedAtMs = messageAtMs,
            matchedCount = if (rule.matchedCount == Int.MAX_VALUE) Int.MAX_VALUE else rule.matchedCount + 1
        )
    }
}
