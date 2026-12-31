package com.omnidev.workspace.domain.engine.fastpath

import com.omnidev.workspace.domain.engine.fastpath.AppLaunchFastPath.InstalledApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A bare "open <app>" resolves locally only when it names exactly one installed app.
 *
 * Every uncertain case falls through to the model: a wrong launch is worse than a slow one.
 */
class AppLaunchFastPathTest {

    private val installed = listOf(
        InstalledApp("com.google.android.youtube", "YouTube"),
        InstalledApp("com.whatsapp", "WhatsApp"),
        InstalledApp("com.google.android.apps.photos", "Photos"),
        InstalledApp("com.sec.android.gallery3d", "Gallery"),
        InstalledApp("com.android.chrome", "Chrome"),
        InstalledApp("com.google.android.youtube.music", "YouTube Music"),
        InstalledApp("com.instagram.android", "Instagram")
    )

    @Test
    fun `a bare english command resolves to its app`() {
        assertEquals("com.google.android.youtube", AppLaunchFastPath.resolve("open YouTube", installed))
        assertEquals("com.google.android.youtube", AppLaunchFastPath.resolve("Open youtube", installed))
        assertEquals("com.whatsapp", AppLaunchFastPath.resolve("launch WhatsApp", installed))
        assertEquals("com.android.chrome", AppLaunchFastPath.resolve("open Chrome.", installed))
    }

    @Test
    fun `a bare arabic command resolves to its app`() {
        val apps = installed + InstalledApp("com.example.notes", "ملاحظات")
        assertEquals("com.example.notes", AppLaunchFastPath.resolve("افتح ملاحظات", apps))
    }

    @Test
    fun `a compound command never matches`() {
        assertNull(AppLaunchFastPath.resolve("open YouTube and search for ملخص افلام", installed))
        assertNull(AppLaunchFastPath.resolve("open youtube then play music", installed))
        assertNull(AppLaunchFastPath.resolve("افتح يوتيوب وابحث عن ملخص", installed))
    }

    @Test
    fun `a name that fits more than one app falls through`() {
        val twoYouTubes = listOf(
            InstalledApp("com.google.android.youtube", "YouTube"),
            InstalledApp("com.example.youtube", "YouTube")
        )
        assertNull(AppLaunchFastPath.resolve("open YouTube", twoYouTubes))
        val twoYous = listOf(InstalledApp("com.you.one", "You"), InstalledApp("com.you.two", "You"))
        assertNull(AppLaunchFastPath.resolve("open You", twoYous))
    }

    @Test
    fun `a unique prefix is allowed and an ambiguous one is not`() {
        assertEquals("com.instagram.android", AppLaunchFastPath.resolve("open Insta", installed))
        assertNull(AppLaunchFastPath.resolve("open You", installed))
    }

    @Test
    fun `anything that is not a bare launch falls through`() {
        assertNull(AppLaunchFastPath.resolve("what is the weather", installed))
        assertNull(AppLaunchFastPath.resolve("open", installed))
        assertNull(AppLaunchFastPath.resolve("", installed))
        assertNull(AppLaunchFastPath.resolve("is YouTube open?", installed))
        assertNull(AppLaunchFastPath.resolve("open YouTube?", installed))
        assertNull(AppLaunchFastPath.resolve("افتح يوتيوب؟", installed))
        assertNull(AppLaunchFastPath.resolve("open the app that plays videos for me now", installed))
        assertNull(AppLaunchFastPath.resolve("send a message on WhatsApp", installed))
    }

    @Test
    fun `an app that is not installed falls through`() {
        assertNull(AppLaunchFastPath.resolve("open Netflix", installed))
    }
}
