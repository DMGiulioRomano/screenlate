package com.vpr.screenlate.settings

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.vpr.screenlate.core.common.log.Log
import java.io.File

/**
 * Frees the works that earlier versions queued to wait for a connection. WorkManager would watch the network for them,
 * which takes a permission the app no longer has, and the file imports queued behind them would never start. Without that
 * condition they run, and the import worker ends an old download by itself.
 */
object NetworkWorks {
    private const val TAG = "NetworkWorks"
    private const val DATABASE = "androidx.work.workdb"

    /** The states of works that have not finished: enqueued, running and blocked by another one. */
    private const val UNFINISHED = "(0, 1, 4)"
    private const val WAITING = "required_network_type != 0 AND state IN $UNFINISHED"

    /** Must run before WorkManager opens its database. */
    fun release(context: Context) = release(File(context.noBackupFilesDir, DATABASE))

    internal fun release(database: File) {
        if (!database.exists()) return
        runCatching {
            val flags = SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
            SQLiteDatabase.openDatabase(database.path, null, flags).use { release(it) }
        }.onFailure { Log.w(TAG, "Freeing the works that wait for a network failed: ${it.javaClass.simpleName}") }
    }

    private fun release(database: SQLiteDatabase) {
        val waiting = database.rawQuery("SELECT COUNT(*) FROM WorkSpec WHERE $WAITING", null)
            .use { it.moveToFirst() && it.getInt(0) > 0 }
        if (!waiting) return
        val columns = database.rawQuery("PRAGMA table_info(WorkSpec)", null).use { cursor ->
            val name = cursor.getColumnIndexOrThrow("name")
            buildSet { while (cursor.moveToNext()) add(cursor.getString(name)) }
        }
        // Newer versions of WorkManager keep the whole network request too.
        val request = if ("required_network_request" in columns) ", required_network_request = x''" else ""
        database.beginTransaction()
        try {
            database.execSQL("UPDATE WorkSpec SET required_network_type = 0$request WHERE $WAITING")
            // WorkManager's own mark for a database it changed: it drops the jobs it gave the system and queues them again.
            database.execSQL("INSERT OR REPLACE INTO Preference (`key`, long_value) VALUES ('reschedule_needed', 1)")
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }
}
