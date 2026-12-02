package com.omnidev.workspace.data.tools

import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/** Snapshot of the exact file shown in an outbound confirmation. */
internal class WorkspaceAttachment private constructor(val name: String, val mime: String, val bytes: ByteArray) {
    val summary: String
        get() {
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return "$name, ${bytes.size} bytes ($mime)\nSHA-256: $hash"
        }

    companion object {
        suspend fun read(root: String?, path: String, maxBytes: Int): WorkspaceAttachment? = withContext(Dispatchers.IO) {
            if (root.isNullOrBlank() || path.isBlank()) return@withContext null
            try {
                val directory = File(root).canonicalFile
                val input = File(path)
                val file = (if (input.isAbsolute) input else File(directory, path)).canonicalFile
                if (directory.parent == null || !file.path.startsWith(directory.path + File.separator) ||
                    !file.isFile || !file.canRead() || file.length() !in 1L..maxBytes ||
                    file.name.any(Char::isISOControl)) return@withContext null
                val extension = file.extension.lowercase(Locale.ROOT)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
                val output = ByteArrayOutputStream()
                file.inputStream().use { stream ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > maxBytes) return@withContext null
                        output.write(buffer, 0, count)
                    }
                }
                if (output.size() == 0) return@withContext null
                WorkspaceAttachment(file.name, mime, output.toByteArray())
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
}
