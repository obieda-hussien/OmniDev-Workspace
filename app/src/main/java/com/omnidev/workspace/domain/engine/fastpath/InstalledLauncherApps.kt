package com.omnidev.workspace.domain.engine.fastpath

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.omnidev.workspace.domain.engine.fastpath.AppLaunchFastPath.InstalledApp

/**
 * The apps this device can open from a launcher, which are the only ones a bare "open X" can mean.
 *
 * A label is what the person sees in their app drawer, so it is what they say. Anything unreadable
 * yields an empty list, and the launch falls through to the model rather than guessing.
 */
internal object InstalledLauncherApps {

    fun read(context: Context): List<InstalledApp> = try {
        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .mapNotNull { resolved ->
                val packageName = resolved.activityInfo?.packageName ?: return@mapNotNull null
                val label = resolved.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) null else InstalledApp(packageName, label)
            }
            .distinctBy { it.packageName }
    } catch (_: Exception) {
        emptyList()
    }
}
