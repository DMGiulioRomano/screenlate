package com.vpr.screenlate.backup

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A backup counts as saved only when the written file reads back whole. */
class BackupCheckTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val contents by lazy {
        val model = temp.newFolder("detector").apply { File(this, "model.bin").writeBytes(ByteArray(5000) { (it * 31).toByte() }) }
        val dictionary = temp.newFolder("dictionary").apply { File(this, "blob.bin").writeText("blob") }
        BackupArchive.Contents(
            manifest = BackupManifest(appVersion = "1.0", createdAt = 2, sections = BackupSection.entries),
            settings = JsonObject(emptyMap()),
            dictionaries = BackupDictionaryList(emptyList()),
            models = mapOf("detector" to (model to listOf(File(model, "model.bin")))),
            dictionaryFiles = mapOf(0 to dictionary),
        )
    }

    /** Writes [contents] to a document that keeps what [stored] makes of it, and checks it. */
    private suspend fun writeTo(stored: (ByteArray) -> ByteArray): Result<Unit> {
        val document = ByteArrayOutputStream()
        return runCatching { BackupArchive.writeChecked(contents, { document }, { ByteArrayInputStream(stored(document.toByteArray())) }) }
    }

    @Test
    fun `a backup that reads back whole is accepted`() = runTest {
        assertThat(writeTo { it }.isSuccess).isTrue()
    }

    @Test
    fun `a changed byte in a model or dictionary file is found`() = runTest {
        for (entry in listOf("models/detector/model.bin", "dictionary-files/0/blob.bin")) {
            val error = writeTo { it.damaged(entry) }.exceptionOrNull()
            assertThat(error).isInstanceOf(DamagedBackupException::class.java)
            assertThat(error).hasCauseThat().isInstanceOf(ZipException::class.java)
        }
    }

    @Test
    fun `a file cut short, empty or replaced by another backup is found`() = runTest {
        val other = ByteArrayOutputStream().also {
            BackupArchive.write(it, BackupArchive.Contents(contents.manifest.copy(createdAt = 1), contents.settings, contents.dictionaries))
        }.toByteArray()
        for (stored in listOf<(ByteArray) -> ByteArray>({ it.copyOf(it.size - 30) }, { it.copyOf(it.size / 2) }, { ByteArray(0) }, { other })) {
            assertThat(writeTo(stored).exceptionOrNull()).isInstanceOf(DamagedBackupException::class.java)
        }
    }

    @Test
    fun `a file that cannot be read again is not accepted`() = runTest {
        for (open in listOf<() -> InputStream?>({ null }, { throw SecurityException("denied") })) {
            val error = runCatching { BackupArchive.writeChecked(contents, { ByteArrayOutputStream() }, open) }.exceptionOrNull()
            assertThat(error).isInstanceOf(DamagedBackupException::class.java)
        }
    }

    @Test
    fun `a failed write is reported as such and nothing is read`() = runTest {
        val full = object : OutputStream() {
            override fun write(b: Int) = throw IOException("full")
        }
        val error = runCatching { BackupArchive.writeChecked(contents, { full }, { error("read") }) }.exceptionOrNull()
        assertThat(error).hasMessageThat().isEqualTo("full")
    }
}

/** The archive with the packed data of [entry] made unreadable, and everything else as it was. */
internal fun ByteArray.damaged(entry: String): ByteArray {
    val name = entry.toByteArray()
    // The first occurrence of the name is in the entry's local header, right before its data.
    val header = (0..size - name.size).first { start -> name.indices.all { this[start + it] == name[it] } }
    // Block type 3, which deflate does not have.
    return copyOf().also { it[header + name.size] = 7 }
}
