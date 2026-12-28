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
            // Newer copies of the dictionary catalog; the app now reads its own.
            File(files, "catalog.json"),
            File(files, "catalog-v2.json"),
            File(files, "catalog-v2.json.tmp"),
            // The list of audio collections to download, and unfinished downloads of them.
            File(noBackup, "offline-audio-catalog.json"),
            File(noBackup, "offline-audio-catalog.json.tmp"),
            File(noBackup, "audio-downloads"),
        ) +
            // Downloaded pronunciations; the ones read from installed collections are in a directory of their own.
            File(cache, "audio").listFiles { file -> file.isFile }.orEmpty()
        leftovers.filter { it.exists() }.forEach { if (!it.deleteRecursively()) Log.w(TAG, "Could not delete ${it.name}") }
    }
}
