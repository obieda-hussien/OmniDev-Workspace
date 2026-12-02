package com.omnidev.workspace.data.integration

import android.content.ContentResolver
import android.content.ContentUris
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import com.omnidev.workspace.data.tools.ToolExecutionResult
import java.io.ByteArrayOutputStream
import java.io.IOException

internal object TelegramDevicePhoto {
    suspend fun sendLatest(resolver: ContentResolver, upload: TelegramMediaUpload): ToolExecutionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return failure("Photo library lookup requires Android 8 or later.")
        val library = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME)
        val sort = Bundle().apply {
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media._ID))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(ContentResolver.QUERY_ARG_LIMIT, 1)
        }
        return try {
            val photo = resolver.query(library, columns, sort, null)?.use { rows ->
                if (rows.moveToFirst()) ContentUris.withAppendedId(library, rows.getLong(0)) to rows.getString(1)
                else null
            } ?: return failure("Android returned no accessible photos. Check Omni's photo access in Android settings.")
            val mimeType = resolver.getType(photo.first)
            if (mimeType == null || !mimeType.startsWith("image/")) return failure("Android did not confirm the photo type.")
            val bytes = resolver.openInputStream(photo.first)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > TelegramMediaUpload.Kind.PHOTO.maxBytes) {
                        return failure("This photo exceeds Telegram's photo limit. Use /attach file for a workspace copy.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: return failure("Android could not open this photo.")
            upload.libraryPhoto(photo.second ?: "photo", mimeType, bytes)
        } catch (_: SecurityException) {
            failure("Android denied photo access. Check Omni's photo permission in Android settings.")
        } catch (_: IOException) {
            failure("Android could not read this photo.")
        }
    }

    private fun failure(message: String) = ToolExecutionResult(message, isError = true)
}
