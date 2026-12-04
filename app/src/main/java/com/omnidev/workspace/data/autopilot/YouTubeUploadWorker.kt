package com.omnidev.workspace.data.autopilot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.util.Xml
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.omnidev.workspace.R
import com.omnidev.workspace.domain.autopilot.YouTubeUpload
import com.omnidev.workspace.domain.autopilot.YouTubeWatchPolicy
import java.io.ByteArrayOutputStream
import java.net.URL
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

class YouTubeUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30 || applicationContext.getSystemService(UserManager::class.java)?.isUserUnlocked != true)
            return@withContext Result.success()
        val revision = inputData.getString("revision") ?: return@withContext Result.success()
        val rule = YouTubeUploadWatch.current(applicationContext)?.takeIf { it.revision == revision }
            ?: return@withContext Result.success()
        try {
            val entries = YouTubeFeed.read(rule.channel)
            YouTubeUploadWatch.record(applicationContext, revision, entries)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            YouTubeUploadWatch.noteFailure(applicationContext, revision)
        }
        // A poll failure uses the normal interval, not repeated backoff/network calls.
        Result.success()
    }
}

internal object YouTubeUploadWatch {
    private const val WORK = "omni_youtube_public_upload_watch"
    private const val PREFS = "omni_youtube_public_watch"
    private const val CHANNEL = "omni_youtube_watch"
    private const val NOTIFICATION_ID = 0x5954
    private val lock = Any()

    data class Rule(
        val revision: String,
        val channel: String,
        val started: Long,
        val last: YouTubeUpload?,
        val lastCheck: Long,
        val failed: Boolean,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun current(context: Context): Rule? = synchronized(lock) {
        val p = prefs(context)
        val revision = p.getString("revision", null) ?: return@synchronized null
        val channel = p.getString("channel", null)?.takeIf { YouTubeWatchPolicy.channelId(it) == it }
            ?: return@synchronized null
        val video = p.getString("video", null)?.takeIf(YouTubeWatchPolicy::validVideo)
        Rule(revision, channel, p.getLong("start", 0), video?.let {
            YouTubeUpload(channel, it, p.getLong("published", 0), p.getString("title", "").orEmpty())
        }, p.getLong("lastCheck", 0), p.getBoolean("failed", false))
    }

    fun start(context: Context, raw: String) = synchronized(lock) {
        check(Build.VERSION.SDK_INT >= 30 && context.getSystemService(UserManager::class.java)?.isUserUnlocked == true)
        val channel = requireNotNull(YouTubeWatchPolicy.channelId(raw))
        check(current(context) == null)
        val revision = UUID.randomUUID().toString()
        check(prefs(context).edit().clear().putString("revision", revision).putString("channel", channel)
            .putLong("start", System.currentTimeMillis()).commit())
        try {
            val request = PeriodicWorkRequestBuilder<YouTubeUploadWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("revision" to revision)).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.REPLACE, request)
                .result.get(8, TimeUnit.SECONDS)
        } catch (failure: Exception) {
            prefs(context).edit().clear().commit()
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            throw failure
        }
    }

    fun stop(context: Context) = synchronized(lock) {
        val saved = prefs(context).edit().clear().commit()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        check(saved)
    }

    fun noteFailure(context: Context, revision: String) = synchronized(lock) {
        if (current(context)?.revision == revision) {
            prefs(context).edit().putBoolean("failed", true).apply()
        }
    }

    fun record(context: Context, revision: String, entries: List<YouTubeUpload>) = synchronized(lock) {
        val rule = current(context)?.takeIf { it.revision == revision } ?: return@synchronized
        val now = System.currentTimeMillis()
        val latest = YouTubeWatchPolicy.latest(rule.channel, rule.started, now, rule.last, entries)
        val edit = prefs(context).edit().putLong("lastCheck", now).putBoolean("failed", false)
        if (latest != null) edit.putString("video", latest.video).putString("title", latest.title)
            .putLong("published", latest.publishedMs)
        if (edit.commit() && latest != null) alert(context)
    }

    @Suppress("MissingPermission")
    private fun alert(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "YouTube upload watch", NotificationManager.IMPORTANCE_LOW))
            manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("A watched YouTube channel uploaded a video")
                .setContentText("Open Scheduled Tasks → YouTube watch to see it.")
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setAutoCancel(true).build())
        } catch (_: SecurityException) {
            // The in-app result remains available even if notification permission changed.
        }
    }
}

@RequiresApi(30)
private object YouTubeFeed {
    private const val MAX_BYTES = 256 * 1024
    private const val ATOM = "http://www.w3.org/2005/Atom"
    private const val YT = "http://www.youtube.com/xml/schemas/2015"

    fun read(channel: String): List<YouTubeUpload> {
        check(YouTubeWatchPolicy.channelId(channel) == channel)
        val connection = URL("https://www.youtube.com/feeds/videos.xml?channel_id=$channel")
            .openConnection() as HttpsURLConnection
        val deadline = SystemClock.elapsedRealtime() + 15_000
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 7_000
            connection.readTimeout = 7_000
            connection.useCaches = false
            check(connection.responseCode == 200)
            val buffer = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    check(SystemClock.elapsedRealtime() < deadline)
                    val n = input.read(chunk)
                    if (n < 0) break
                    check(buffer.size() + n <= MAX_BYTES)
                    buffer.write(chunk, 0, n)
                }
            }
            return parse(buffer.toByteArray())
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(bytes: ByteArray): List<YouTubeUpload> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(bytes.inputStream(), null)
        val entries = mutableListOf<YouTubeUpload>()
        var entry = false
        var id = ""
        var channel = ""
        var title = ""
        var published = ""
        var field: String? = null
        var seenFeed = false
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.DOCDECL -> error("Unexpected declaration")
                XmlPullParser.END_DOCUMENT -> {
                    check(seenFeed)
                    return entries
                }
                XmlPullParser.START_TAG -> when (parser.depth) {
                    1 -> { check(parser.name == "feed" && parser.namespace == ATOM); seenFeed = true }
                    2 -> if (parser.name == "entry" && parser.namespace == ATOM) {
                        entry = true
                        id = ""; channel = ""; title = ""; published = ""
                    }
                    3 -> if (entry) field = when (parser.namespace to parser.name) {
                        YT to "videoId" -> "id"
                        YT to "channelId" -> "channel"
                        ATOM to "title" -> "title"
                        ATOM to "published" -> "published"
                        else -> null
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF ->
                    if (entry && parser.depth == 3) {
                        val value = parser.text.orEmpty().take(240)
                        when (field) {
                            "id" -> id = (id + value).take(64)
                            "channel" -> channel = (channel + value).take(64)
                            "title" -> title = (title + value).take(180)
                            "published" -> published = (published + value).take(64)
                        }
                    }
                XmlPullParser.END_TAG -> when (parser.depth) {
                    3 -> field = null
                    2 -> if (entry && parser.name == "entry" && parser.namespace == ATOM) {
                        val time = runCatching { Instant.parse(published.trim()).toEpochMilli() }.getOrNull()
                        if (time != null && entries.size < 50) {
                            val safeTitle = title.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                            entries += YouTubeUpload(channel.trim(), id.trim(), time, safeTitle)
                        }
                        entry = false
                    }
                }
            }
        }
    }
}
