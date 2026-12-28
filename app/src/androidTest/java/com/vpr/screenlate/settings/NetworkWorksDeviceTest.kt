package com.vpr.screenlate.settings

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkWorksDeviceTest {
    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "network-works-test.db")

    @After
    fun delete() {
        SQLiteDatabase.deleteDatabase(file)
    }

    @Test
    fun unfinishedWorksStopWaitingForANetwork() {
        create(request = true)
        NetworkWorks.release(file)
        read { database ->
            assertThat(networks(database)).containsExactly("queued", 0, "running", 0, "blocked", 0, "done", 1, "import", 0)
            assertThat(requests(database)).containsExactly("queued", 0, "running", 0, "blocked", 0, "done", 2, "import", 0)
            assertThat(needsReschedule(database)).isTrue()
        }
    }

    @Test
    fun aDatabaseOfAnOlderWorkManagerWorksToo() {
        create(request = false)
        NetworkWorks.release(file)
        read { database ->
            assertThat(networks(database)).containsExactly("queued", 0, "running", 0, "blocked", 0, "done", 1, "import", 0)
        }
    }

    @Test
    fun nothingChangesWhenNoWorkWaits() {
        create(request = true)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DELETE FROM WorkSpec WHERE id IN ('queued', 'running', 'blocked')")
        }
        NetworkWorks.release(file)
        read { database ->
            assertThat(networks(database)).containsExactly("done", 1, "import", 0)
            assertThat(needsReschedule(database)).isFalse()
        }
    }

    @Test
    fun aMissingOrUnknownDatabaseIsLeftAlone() {
        NetworkWorks.release(file)
        assertThat(file.exists()).isFalse()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.execSQL("CREATE TABLE Other (id TEXT)") }
        NetworkWorks.release(file)
        assertThat(file.exists()).isTrue()
    }

    private fun create(request: Boolean) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { database ->
            val column = if (request) ", required_network_request BLOB NOT NULL DEFAULT x''" else ""
            database.execSQL("CREATE TABLE WorkSpec (id TEXT PRIMARY KEY, state INTEGER, required_network_type INTEGER$column)")
            database.execSQL("CREATE TABLE Preference (`key` TEXT NOT NULL PRIMARY KEY, long_value INTEGER)")
            database.execSQL(
                "INSERT INTO WorkSpec (id, state, required_network_type) VALUES " +
                    "('queued', 0, 1), ('running', 1, 1), ('blocked', 4, 1), ('done', 2, 1), ('import', 0, 0)",
            )
            if (request) database.execSQL("UPDATE WorkSpec SET required_network_request = x'0102' WHERE required_network_type = 1")
        }
    }

    private fun read(block: (SQLiteDatabase) -> Unit) =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use(block)

    private fun networks(database: SQLiteDatabase): Map<String, Int> = map(database, "required_network_type")

    private fun requests(database: SQLiteDatabase): Map<String, Int> = map(database, "length(required_network_request)")

    private fun map(database: SQLiteDatabase, value: String): Map<String, Int> =
        database.rawQuery("SELECT id, $value FROM WorkSpec", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1)) }
        }

    private fun needsReschedule(database: SQLiteDatabase): Boolean =
        database.rawQuery("SELECT long_value FROM Preference WHERE `key` = 'reschedule_needed'", null)
            .use { it.moveToFirst() && it.getInt(0) == 1 }
}
