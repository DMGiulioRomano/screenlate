package com.vpr.screenlate.backup

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Backups whose first model or dictionary file was damaged when they were written. */
class BackupRepairTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun directory(name: String, vararg files: String) =
        temp.newFolder(name).apply { files.forEach { File(this, it).writeText("$name/$it ".repeat(50)) } }

    private fun backup(models: List<String> = listOf("detector", "reader")): ByteArray = ByteArrayOutputStream().also {
        BackupArchive.write(
            it,
            BackupArchive.Contents(
                manifest = BackupManifest(appVersion = "1.0", createdAt = 1, sections = BackupSection.entries),
                settings = JsonObject(emptyMap()),
                dictionaries = BackupDictionaryList(emptyList()),
                models = models.associateWith { id ->
                    val directory = directory(id, "LICENSE", "model.mnn")
                    directory to directory.listFiles()!!.sorted()
                },
                dictionaryFiles = mapOf(0 to directory("a", "blob.bin", "index.json"), 1 to directory("b", "blob.bin")),
            ),
        )
    }.toByteArray()

    /** Reads [bytes] around the damage; the names of the files that came through, and the damaged one. */
    private suspend fun read(bytes: ByteArray): Pair<List<String>, String?> {
        var opened = 0
        return readAroundDamage(open = { opened++; ByteArrayInputStream(bytes) }) { input, damaged ->
            val files = mutableListOf<String>()
            BackupArchive.read(input, object : BackupArchive.Reader {
                private fun keep(name: String, input: InputStream) {
                    val text = input.readBytes().decodeToString()
                    files += if (text.isEmpty()) "$name (empty)" else name
                }

                override suspend fun font(name: String, input: InputStream) = keep(name, input)
                override suspend fun modelFile(id: String, path: String, input: InputStream) = keep("$id/$path", input)
                override suspend fun dictionaryFile(index: Int, path: String, input: InputStream) = keep("$index/$path", input)
                override suspend fun dictionaryDone(index: Int) = Unit
            })
            files.toList() to damaged
        }.also { assertThat(opened).isEqualTo(if (it.second == null) 1 else 3) }
    }

    @Test
    fun `a whole backup is read once as it is`() = runTest {
        val (files, damaged) = read(backup())
        assertThat(damaged).isNull()
        assertThat(files).containsExactly(
            "detector/LICENSE", "detector/model.mnn", "reader/LICENSE", "reader/model.mnn", "0/blob.bin", "0/index.json", "1/blob.bin",
        ).inOrder()
    }

    @Test
    fun `a damaged first model file comes empty and all the others whole`() = runTest {
        val (files, damaged) = read(backup().damaged("models/detector/LICENSE"))
        assertThat(damaged).isEqualTo("models/detector/LICENSE")
        assertThat(files).containsExactly(
            "detector/LICENSE (empty)", "detector/model.mnn", "reader/LICENSE", "reader/model.mnn", "0/blob.bin", "0/index.json", "1/blob.bin",
        ).inOrder()
    }

    @Test
    fun `without models it is the first dictionary file`() = runTest {
        val (files, damaged) = read(backup(models = emptyList()).damaged("dictionary-files/0/blob.bin"))
        assertThat(damaged).isEqualTo("dictionary-files/0/blob.bin")
        assertThat(files).containsExactly("0/blob.bin (empty)", "0/index.json", "1/blob.bin").inOrder()
    }

    @Test
    fun `damage anywhere else still refuses the backup`() = runTest {
        val whole = backup()
        val both = whole.damaged("models/detector/LICENSE")
        for (bytes in listOf(whole.damaged("models/reader/model.mnn"), both.damaged("dictionary-files/1/blob.bin"), whole.damaged(BackupLayout.SETTINGS))) {
            assertThat(runCatching { read(bytes) }.exceptionOrNull()).isInstanceOf(ZipException::class.java)
        }
    }

    @Test
    fun `a damaged backup that is also cut short or has something after it is refused`() = runTest {
        val bytes = backup().damaged("models/detector/LICENSE")
        for (other in listOf(bytes.copyOf(bytes.size - 1), bytes.copyOf(bytes.size / 2), bytes + 0)) {
            assertThat(runCatching { read(other) }.exceptionOrNull()).isInstanceOf(ZipException::class.java)
        }
    }

    @Test
    fun `the list of entries is found behind any amount of data`() {
        // Around the size of the blocks the end of the file is read in.
        for (size in listOf(0, 1, TAIL_BLOCK - 1, TAIL_BLOCK, TAIL_BLOCK + 1, 2 * TAIL_BLOCK + 10)) {
            val model = File(temp.root, "model-$size").apply { mkdirs() }
            val weights = File(model, "weights").apply { writeBytes(kotlin.random.Random(size).nextBytes(size)) }
            val bytes = ByteArrayOutputStream().also {
                BackupArchive.write(
                    it,
                    BackupArchive.Contents(
                        manifest = BackupManifest(appVersion = "1.0", createdAt = 1, sections = emptyList()),
                        settings = JsonObject(emptyMap()),
                        dictionaries = BackupDictionaryList(emptyList()),
                        models = mapOf("m" to (model to listOf(weights))),
                    ),
                )
            }.toByteArray()
            assertThat(firstFile(ByteArrayInputStream(bytes))?.name).isEqualTo("models/m/weights")
        }
    }

    @Test
    fun `a backup of settings alone has no such file`() {
        val bytes = ByteArrayOutputStream().also {
            val manifest = BackupManifest(appVersion = "1.0", createdAt = 1, sections = emptyList())
            BackupArchive.write(it, BackupArchive.Contents(manifest, JsonObject(emptyMap()), BackupDictionaryList(emptyList())))
        }.toByteArray()
        assertThat(firstFile(ByteArrayInputStream(bytes))).isNull()
        assertThat(firstFile(ByteArrayInputStream(ByteArray(0)))).isNull()
        assertThat(firstFile(ByteArrayInputStream(ByteArray(100)))).isNull()
    }
}
