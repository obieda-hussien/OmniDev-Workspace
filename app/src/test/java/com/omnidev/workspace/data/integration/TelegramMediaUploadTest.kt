package com.omnidev.workspace.data.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class TelegramMediaUploadTest {
    @get:Rule val temporary = TemporaryFolder()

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
