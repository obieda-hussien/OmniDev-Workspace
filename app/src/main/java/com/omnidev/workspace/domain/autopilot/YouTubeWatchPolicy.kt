package com.omnidev.workspace.domain.autopilot

internal data class YouTubeUpload(val channel: String, val video: String, val publishedMs: Long, val title: String)

internal object YouTubeWatchPolicy {
    private val channel = Regex("UC[A-Za-z0-9_-]{22}")
    private val channelUrl = Regex("https://(?:www\\.)?youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})/?")
    private val video = Regex("[A-Za-z0-9_-]{11}")
    private val order = compareBy<YouTubeUpload>({ it.publishedMs }, { it.video })

    fun validVideo(value: String): Boolean = video.matches(value)

    fun channelId(raw: String): String? {
        val value = raw.trim()
        return value.takeIf(channel::matches) ?: channelUrl.matchEntire(value)?.groupValues?.get(1)
    }

    /** Only events published after opt-in; a title edit is not a new upload. */
    fun latest(channel: String, started: Long, now: Long, last: YouTubeUpload?, entries: List<YouTubeUpload>): YouTubeUpload? =
        entries.asSequence().filter { it.channel == channel && validVideo(it.video) &&
            it.publishedMs > started && it.publishedMs <= now &&
            (last == null || (it.video != last.video && order.compare(it, last) > 0))
        }.maxWithOrNull(order)
}
