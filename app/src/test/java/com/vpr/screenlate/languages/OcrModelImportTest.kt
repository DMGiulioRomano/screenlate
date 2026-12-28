package com.vpr.screenlate.languages

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Which picked files are taken for a recognition model, and why the others are not. */
class OcrModelImportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val reader = zip("inference.onnx" to "reader")
    private val detector = zip("inference.onnx" to "detector")

    private val entries = listOf(
        model("reader-zh", "zh", "reader", reader, requires = listOf("detector")),
        model("reader-ja", "ja", "reader", reader, requires = listOf("detector")),
        model("detector-zh", "zh", "detector", detector),
        CatalogEntry(id = "d", title = "D", kind = DictionaryKind.TERM, sourceLanguage = "zh", downloadUrl = "https://example.org/d.zip", sha256 = sha256(reader)),
    )

    private val installed = mutableListOf<String>()

    private suspend fun import(bytes: ByteArray, name: String = "file.zip", models: Set<String> = emptySet()): ModelImport =
        importModel(
            name,
            entries,
            open = { ByteArrayInputStream(bytes) },
            copy = File(folder.root, "copy"),
            hasModel = { it in models || it in installed },
        ) { entry, file ->
            assertThat(file.readBytes()).isEqualTo(bytes)
            installed += entry.model!!
        }

    @Test
    fun `a model of the catalog is installed whatever the file is called`() = runTest {
        val result = import(reader, name = "download (3).bin", models = setOf("detector"))

        assertThat(result).isEqualTo(ModelImport.Installed(entries[0], languages = listOf("zh", "ja"), missing = emptyList()))
        assertThat(installed).containsExactly("reader")
        assertThat(folder.root.list()).isEmpty()
    }

    @Test
    fun `an installed model names the models it still needs`() = runTest {
        assertThat((import(reader) as ModelImport.Installed).missing).containsExactly(entries[2])
        assertThat((import(detector) as ModelImport.Installed).missing).isEmpty()
        assertThat((import(reader) as ModelImport.Installed).missing).isEmpty()
    }

    @Test
    fun `a file named or sized like a model but with other content is refused as altered`() = runTest {
        val cut = reader.copyOf(reader.size - 3)
        val changed = reader.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }

        assertThat(import(cut, name = "reader.zip")).isEqualTo(ModelImport.Altered(entries[0], sha256(cut)))
        // A browser numbers a second download of the same file.
        assertThat(import(cut, name = "Reader (1).zip")).isEqualTo(ModelImport.Altered(entries[0], sha256(cut)))
        assertThat(import(changed, name = "x")).isEqualTo(ModelImport.Altered(entries[0], sha256(changed)))
        assertThat(installed).isEmpty()
        assertThat(folder.root.list()).isEmpty()
    }

    @Test
    fun `a dictionary is told apart from an unknown file`() = runTest {
        val dictionary = zip("styles.css" to "", "index.json" to "{}", "term_bank_1.json" to "[]")
        val nested = zip("model/index.json" to "")

        assertThat(import(dictionary)).isEqualTo(ModelImport.Dictionary)
        assertThat(import(nested)).isEqualTo(ModelImport.Unknown(sha256(nested)))
        assertThat(import(byteArrayOf(1, 2, 3))).isEqualTo(ModelImport.Unknown(sha256(byteArrayOf(1, 2, 3))))
        assertThat(import(ByteArray(0))).isEqualTo(ModelImport.Unknown(sha256(ByteArray(0))))
        assertThat(installed).isEmpty()
    }

    @Test
    fun `a file larger than every model is not read to its end`() = runTest {
        val limit = entries.filter { it.isModel }.maxOf { it.downloadSize }.toInt()
        var read = 0
        val endless = object : java.io.InputStream() {
            override fun read(): Int = 7.also { read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = len.also { read += it }
        }

        val result = importModel("x", entries, { endless }, File(folder.root, "copy"), { false }) { _, _ -> error("installed") }

        assertThat(result).isEqualTo(ModelImport.Unknown(sha256 = null))
        assertThat(read).isLessThan(limit + 1_000_000)
        // A large dictionary is still recognised by its start.
        val large = zip("index.json" to "{}", "term_bank_1.json" to (1..limit).joinToString { "$it" })
        assertThat(import(large)).isEqualTo(ModelImport.Dictionary)
    }

    @Test
    fun `a file that cannot be read or installed says why and leaves nothing behind`() = runTest {
        suspend fun failure(open: () -> java.io.InputStream?, install: suspend (CatalogEntry, File) -> Unit = { _, _ -> }) =
            importModel("x", entries, open, File(folder.root, "copy"), { false }, install)

        assertThat(failure(open = { null })).isEqualTo(ModelImport.Failed(null))
        assertThat(failure(open = { throw IOException("gone") })).isEqualTo(ModelImport.Failed("gone"))
        assertThat(failure({ ByteArrayInputStream(reader) }) { _, _ -> throw IOException("No space left on device") })
            .isEqualTo(ModelImport.Failed("No space left on device"))
        assertThat(folder.root.list()).isEmpty()
    }

    private fun model(id: String, language: String, model: String, archive: ByteArray, requires: List<String> = emptyList()) = CatalogEntry(
        id = id, title = id, declaredCategory = CatalogCategory.OCR_MODEL, sourceLanguage = language, model = model, engine = "paddle",
        version = "1", downloadUrl = "asset:///bundled/$model.zip", downloadSize = archive.size.toLong(), sha256 = sha256(archive), requires = requires,
    )

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, text) in files) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun sha256(bytes: ByteArray): String {
        val file = File.createTempFile("sha", null)
        return try {
            file.writeBytes(bytes)
            OcrModelStore.sha256(file)
        } finally {
            file.delete()
        }
    }
}
