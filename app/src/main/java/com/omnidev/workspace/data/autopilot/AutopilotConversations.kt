package com.omnidev.workspace.data.autopilot

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** One conversation the watch has seen, and whether the owner bound a reply grant to it. */
internal data class WatchedConversation(
    val digest: String,
    val label: String?,
    val granted: Boolean,
    val lastSeenMs: Long,
    /** The name this conversation was granted under, so a later rename keeps the grant matchable. */
    val grantLabel: String? = null,
)

/**
 * The conversations a watch has seen, keyed by digest.
 *
 * A reply grant lives here as `granted` on a digest, so a rename cannot revoke it and a shared
 * display name cannot widen it. The label is kept for display only.
 */
internal class ConversationBookStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
) {
    companion object {
        const val MAX_CONVERSATIONS = 50
        private val DIGEST = Regex("[0-9a-f]{64}")
    }

    fun read(): List<WatchedConversation> {
        val raw = readSnapshot() ?: return emptyList()
        return try {
            val root = JSONObject(raw)
            val list = if (root.has("conversations")) root.getJSONArray("conversations") else return emptyList()
            buildList {
                for (index in 0 until list.length()) {
                    val item = list.optJSONObject(index) ?: continue
                    val digest = item.optString("digest")
                    if (!digest.matches(DIGEST)) continue
                    add(
                        WatchedConversation(
                            digest = digest,
                            label = item.optString("label").takeIf { it.isNotEmpty() },
                            granted = item.optBoolean("granted"),
                            lastSeenMs = item.optLong("lastSeen"),
                            grantLabel = item.optString("grantLabel").takeIf { it.isNotEmpty() },
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Records that this conversation posted. A rename updates the label and keeps any grant. */
    fun remember(digest: String, label: String?, nowMs: Long) = update(digest) { existing ->
        WatchedConversation(
            digest = digest,
            label = label ?: existing?.label,
            granted = existing?.granted == true,
            lastSeenMs = nowMs,
            grantLabel = existing?.grantLabel,
        )
    }

    /** Binds a reply grant to this conversation. The owner's own pick is what calls this. */
    fun grant(digest: String, label: String?, nowMs: Long) = update(digest) { existing ->
        WatchedConversation(
            digest = digest,
            label = label ?: existing?.label,
            granted = true,
            lastSeenMs = existing?.lastSeenMs ?: nowMs,
            grantLabel = label ?: existing?.grantLabel,
        )
    }

    private fun update(digest: String, build: (WatchedConversation?) -> WatchedConversation) {
        if (!digest.matches(DIGEST)) return
        val current = read()
        val next = current.filterNot { it.digest == digest } + build(current.firstOrNull { it.digest == digest })
        write(next.sortedByDescending { it.lastSeenMs }.take(MAX_CONVERSATIONS))
    }

    private fun write(conversations: List<WatchedConversation>) {
        val array = JSONArray()
        conversations.forEach { conversation ->
            array.put(
                JSONObject()
                    .put("digest", conversation.digest)
                    .put("granted", conversation.granted)
                    .put("lastSeen", conversation.lastSeenMs)
                    .apply {
                        conversation.label?.let { put("label", it) }
                        conversation.grantLabel?.let { put("grantLabel", it) }
                    }
            )
        }
        writeSnapshot(JSONObject().put("conversations", array).toString())
    }
}

/** The conversation book on this device. */
internal object AutopilotConversations {
    private const val FILE_NAME = "omni-autopilot-conversations-v1.json"
    private var instance: ConversationBookStore? = null

    fun remember(context: Context, digest: String, label: String?) = runCatching {
        store(context).remember(digest, label, System.currentTimeMillis())
    }

    /** Called when the owner picks a conversation: that pick is the grant. */
    fun grant(context: Context, digest: String, label: String?) = runCatching {
        store(context).grant(digest, label, System.currentTimeMillis())
    }

    fun read(context: Context): List<WatchedConversation> =
        runCatching { store(context).read() }.getOrDefault(emptyList())

    @Synchronized
    private fun store(context: Context): ConversationBookStore {
        check(!context.isDeviceProtectedStorage) { "Autopilot needs credential-protected storage" }
        return instance ?: run {
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE_NAME))
            ConversationBookStore(
                readSnapshot = {
                    try {
                        file.readFully().toString(Charsets.UTF_8)
                    } catch (_: FileNotFoundException) {
                        null
                    }
                },
                writeSnapshot = { persist(file, it) },
            ).also { instance = it }
        }
    }

    private fun persist(file: AtomicFile, record: String) {
        val expected = record.toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(expected)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        if (!file.readFully().contentEquals(expected)) throw IOException("Autopilot conversations not committed")
    }
}
