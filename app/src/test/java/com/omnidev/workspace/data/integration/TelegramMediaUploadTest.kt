package com.omnidev.workspace.data.integration

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class TelegramMediaUploadTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun reusableStickerIsBoundToPairedChatAndRejectsExternalInput() = runBlocking {
        val upload = TelegramMediaUpload("unused", 42) { true }
        assertTrue(upload.permitsBotAction("send_sticker", emptyMap()))
        assertFalse(upload.permitsBotAction("send_sticker", mapOf("chat_id" to "42")))
        assertFalse(upload.permitsBotAction("send_sticker", mapOf("chat_id" to "43")))
        assertEquals("INVALID_TOOL_ARGUMENTS", upload.stickerById("https://example.com/s.webp").classification)
        assertEquals("USER_ACTION_REQUIRED", TelegramMediaUpload("unused", 42) { false }
            .stickerById("abc_123").classification)
    }

    @Test fun onlyReadableFilesInsideTheWorkspaceCanBeUploaded() {
        val root = temporary.newFolder("workspace")
        val picture = root.resolve("screen.jpg").apply { writeText("image") }
        val outside = temporary.newFile("outside.jpg")
        Files.createSymbolicLink(root.resolve("shortcut.jpg").toPath(), outside.toPath())

        assertEquals(picture.canonicalFile, TelegramMediaUpload.scopedFile(root.path, "screen.jpg"))
        assertEquals(picture.canonicalFile, TelegramMediaUpload.scopedFile(root.path, picture.path))
        assertNull(TelegramMediaUpload.scopedFile(root.path, "../outside.jpg"))
        assertNull(TelegramMediaUpload.scopedFile(root.path, outside.path))
        assertNull(TelegramMediaUpload.scopedFile(root.path, "shortcut.jpg"))
        assertNull(TelegramMediaUpload.scopedFile(root.path, "."))
        assertNull(TelegramMediaUpload.scopedFile(null, picture.path))
    }
}
