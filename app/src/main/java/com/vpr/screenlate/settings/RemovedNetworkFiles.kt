package com.vpr.screenlate.settings

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.vpr.screenlate.core.common.log.Log
import java.io.File

/** Deletes what the app stored for its network features before it dropped them: files and notification channels. */
object RemovedNetworkFiles {
    private const val TAG = "RemovedNetworkFiles"
    private val channels = listOf("app_updates")

    fun clear(context: Context) {
        clear(context.filesDir, context.noBackupFilesDir, context.cacheDir)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            channels.forEach(manager::deleteNotificationChannel)
        }
    }

    internal fun clear(files: File, noBackup: File, cache: File) {
        val leftovers = listOf(
            // Downloaded versions of the app.
            File(cache, "updates"),
        )
        leftovers.filter { it.exists() }.forEach { if (!it.deleteRecursively()) Log.w(TAG, "Could not delete ${it.name}") }
    }
}
