package com.omnidev.workspace.data.creator

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Internal, unregistered transport. Access token must belong to the approved account and local grant. */
internal class YouTubeUploadTransport(private val token: String) : YouTubePrivateUpload.Transport {
    init {
        require(token.length in 16..8192 && token.all { it.code in 33..126 })
    }

    override fun channelMatches(channelId: String): Boolean {
        return execute(request(CHANNELS).get().build()).use { response ->
            if (!response.isSuccessful) return@use false
            val json = try { JSONObject(boundedReply(response)) } catch (_: org.json.JSONException) { return@use false }
            val items = json.optJSONArray("items") ?: return@use false
            !json.has("nextPageToken") && items.length() == 1 && items.optJSONObject(0)?.optString("id") == channelId
        }
    }

    override fun start(metadata: JSONObject, mime: String, contentLength: Long): String {
        // Defense in depth: never initiate a non-private upload through this transport.
        val status = metadata.optJSONObject("status")
        check(status?.optString("privacyStatus") == "private" && !status.has("publishAt"))
        val payload = metadata.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val start = request(START).header("X-Upload-Content-Type", mime)
            .header("X-Upload-Content-Length", contentLength.toString())
            .post(payload.oneShot()).build()
        return execute(start).use { response ->
            if (!response.isSuccessful) throw unavailable()
            response.headers.values("Location").singleOrNull() ?: throw unavailable()
        }
    }

    override fun put(url: HttpUrl, mime: String, range: String, buffer: ByteArray, count: Int): YouTubePrivateUpload.Reply {
        val safe = YouTubePrivateUpload.sessionUrl(url.toString())
        val body = buffer.toRequestBody(mime.toMediaType(), 0, count)
        return transfer(request(safe).header("Content-Range", range).put(body.oneShot()).build())
    }

    override fun status(url: HttpUrl, contentLength: Long): YouTubePrivateUpload.Reply {
        val safe = YouTubePrivateUpload.sessionUrl(url.toString())
        return transfer(request(safe).header("Content-Range", "bytes */$contentLength")
            .put(ByteArray(0).toRequestBody().oneShot()).build())
    }

    // Disallow OkHttp follow-ups for a POST/PUT body even for statuses such as 503 Retry-After: 0.
    private fun RequestBody.oneShot(): RequestBody {
        val original = this
        return object : RequestBody() {
            override fun contentType(): MediaType? = original.contentType()
            override fun contentLength(): Long = original.contentLength()
            override fun isOneShot(): Boolean = true
            override fun writeTo(sink: BufferedSink) = original.writeTo(sink)
        }
    }

    private fun transfer(request: Request): YouTubePrivateUpload.Reply =
        execute(request).use { response ->
            val ranges = response.headers.values("Range")
            if (ranges.size > 1) throw unavailable()
            YouTubePrivateUpload.Reply(response.code, ranges.singleOrNull(),
                if (response.isSuccessful) boundedReply(response) else null)
        }

    private fun request(url: HttpUrl): Request.Builder =
        Request.Builder().url(url).header("Authorization", "Bearer $token")

    private fun execute(request: Request): Response = try {
        HTTP.newCall(request).execute()
    } catch (_: IOException) {
        // The HTTP error can include the secret session URL. Never propagate it.
        throw unavailable()
    }

    private fun boundedReply(response: Response): String = try {
        val limit = YouTubePrivateUpload.MAX_REPLY_BYTES.toLong()
        val reply = response.peekBody(limit + 1)
        if (reply.contentLength() > limit) throw unavailable()
        reply.string()
    } catch (_: IOException) {
        throw unavailable()
    }

    companion object {
        private val HTTP = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(25, TimeUnit.SECONDS).build()
        private val START = "https://www.googleapis.com/upload/youtube/v3/videos".toHttpUrl()
            .newBuilder().addQueryParameter("uploadType", "resumable")
            .addQueryParameter("part", "snippet,status")
            .addQueryParameter("fields", "id,snippet(channelId),status(privacyStatus)").build()
        private val CHANNELS = "https://www.googleapis.com/youtube/v3/channels".toHttpUrl()
            .newBuilder().addQueryParameter("part", "id")
            .addQueryParameter("mine", "true").addQueryParameter("maxResults", "2")
            .addQueryParameter("fields", "nextPageToken,items(id)").build()

        private fun unavailable() = IOException("YouTube did not confirm the upload request.")
    }
}
