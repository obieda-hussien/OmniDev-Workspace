package com.omnidev.workspace.data.tools

/**
 * Human-readable provenance for a saved memory.
 *
 * Returns null when the producing source is unknown, so callers leave the line out instead of
 * printing an empty label. The reference is shortened because it is a long id.
 */
internal fun memorySourceLabel(sourceType: String, sourceRef: String): String? {
    val type = sourceType.trim()
    if (type.isBlank()) return null
    val label = when (type.lowercase()) {
        "chat_message" -> "from a chat message"
        else -> "from " + type.replace('_', ' ').replace('-', ' ').trim()
    }
    val ref = sourceRef.trim()
    val shortRef = if (ref.length > 8) ref.take(8) else ref
    return if (shortRef.isBlank()) label else "$label · $shortRef"
}

/** The same label as a suffix for one recall line, or blank when the source is unknown. */
internal fun memorySourceSuffix(sourceType: String, sourceRef: String): String =
    memorySourceLabel(sourceType, sourceRef)?.let { " ($it)" }.orEmpty()

/**
 * One recall line, shared by every surface that shows a saved memory, so the id, score, category,
 * tags, provenance and age cannot drift apart between tools.
 *
 * [recordedAt] is shown so a reply can tell an old fact from a fresh one; pass 0 when unknown.
 */
internal fun memoryRecallLine(
    id: Long,
    scorePercent: String,
    reason: String,
    category: String,
    content: String,
    tags: String,
    sourceType: String,
    sourceRef: String,
    recordedAt: Long = 0L
): String = buildString {
    append("[ID: $id] ($scorePercent% • $reason) [$category] $content")
    val notes = listOfNotNull(
        memorySourceLabel(sourceType, sourceRef),
        recordedAt.takeIf { it > 0L }?.let { "recorded " + memoryRecordedDate(it) }
    )
    if (notes.isNotEmpty()) append(" (" + notes.joinToString(" · ") + ")")
    if (tags.isNotBlank()) append("\n  Tags: $tags")
}

/** The day a memory was recorded, in UTC so every surface prints the same date. */
internal fun memoryRecordedDate(epochMillis: Long): String =
    java.time.Instant.ofEpochMilli(epochMillis)
        .atZone(java.time.ZoneOffset.UTC)
        .toLocalDate()
        .toString()
