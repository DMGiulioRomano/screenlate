package com.vpr.screenlate.dictionary.api.catalog

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.imports.BundledDictionaries
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import java.io.File
import org.junit.Test

/** The files the build puts into the APK, and the catalog that installs them from there. */
class BundledFilesTest {
    private val files = BundledFiles.parse(File("src/main/assets/catalog/bundled.json").readText())
    private val catalog = DictionaryCatalog.parse(File("src/main/assets/catalog/dictionaries-v2.json").readText())!!
    private val all = files.dictionaries + files.models

    private fun entry(id: String) = catalog.entries.first { it.id == id }

    @Test
    fun `Chinese reads without a download`() {
        assertThat(files.dictionaries.map { it.entry }).containsExactly(
            "cc-cedict", "wiktionary-zh-en", "wiktionary-zh-it-glossary", "cc-cedict-hanzi", "wordfreq-zh",
        ).inOrder()
        assertThat(files.models.map { it.entry }).containsExactly("paddle-detector-v6-zh", "paddle-v6-zh")
        val required = files.models.flatMap { entry(it.entry).requires }
        assertThat(files.models.map { entry(it.entry).model }).containsAtLeastElementsIn(required)
    }

    @Test
    fun `every file is pinned to one version`() {
        assertThat(all.map { it.file }).containsNoDuplicates()
        for (file in all) {
            assertThat(file.sha256).matches("[0-9a-f]{64}")
            assertThat(file.url).startsWith("https://")
            // A moving address would break the build with the next upstream release.
            assertThat(file.url).doesNotContain("latest/download")
            assertThat(file.url).doesNotContain("/main/")
            assertThat(file.url).doesNotContain("/master/")
        }
    }

    @Test
    fun `the files are the ones their catalog entries ask for`() {
        for (file in all) {
            val entry = entry(file.entry)
            assertThat(entry.sha256 ?: file.sha256).isEqualTo(file.sha256)
            // Only a dictionary the app builds has no index.json to name it.
            assertThat(file.title != null).isEqualTo(entry.build != null)
            assertThat(entry.oldTitles).containsAtLeastElementsIn(file.formerTitles + listOfNotNull(file.title))
        }
    }

    @Test
    fun `dictionaries install in the order of the list, in slots no earlier version used`() {
        val names = files.dictionaries.map { it.file }
        assertThat(names).isInOrder()
        // Earlier versions of the app shipped other dictionaries in the slots 10 to 40.
        assertThat(names.map { it.substringBefore('-').toInt() }.min()).isGreaterThan(100)
        assertThat(BundledDictionaries.Asset("110-cc-cedict.zip", 1).displayName).isEqualTo("cc-cedict")
    }

    @Test
    fun `carried files install from the assets`() {
        val applied = files.applyTo(catalog).entries.associateBy { it.id }
        for (file in all) {
            val entry = applied.getValue(file.entry)
            assertThat(entry.isBundled).isTrue()
            assertThat(entry.downloadUrl).isEqualTo("asset:///bundled/${file.file}")
            assertThat(entry.resolveLatest).isFalse()
            // Installed copies are still known by the address they update from.
            assertThat(entry.indexUrl).isEqualTo(entry(file.entry).indexUrl)
        }
        // The same model for another language, and an entry that is not carried.
        assertThat(applied.getValue("paddle-v6-ja").isBundled).isTrue()
        assertThat(applied.getValue("wiktionary-en-ru")).isEqualTo(entry("wiktionary-en-ru"))
        assertThat(applied).hasSize(catalog.entries.size)
    }

    @Test
    fun `an entry that asks for another version keeps its address`() {
        val file = BundledFile("a.zip", "a", "https://example.org/1/a.zip", "1".repeat(64))
        fun model(sha256: String) = CatalogEntry(
            id = "a", title = "A", declaredCategory = CatalogCategory.OCR_MODEL, sourceLanguage = "zh", model = "a", engine = "e",
            version = "1", downloadUrl = "https://example.org/a.zip", sha256 = sha256,
        )
        fun list(sha256: String) = CatalogEntry(
            id = "a", title = "A", kind = DictionaryKind.FREQUENCY, sourceLanguage = "zh", build = BUILD_WORDFREQ,
            version = "1", downloadUrl = "https://example.org/a", sha256 = sha256,
        )
        fun bundled(entry: CatalogEntry) =
            BundledFiles(listOf(file), listOf(file)).applyTo(Catalog(listOf(entry))).entries.single().isBundled

        assertThat(bundled(model("1".repeat(64)))).isTrue()
        assertThat(bundled(model("2".repeat(64)))).isFalse()
        assertThat(bundled(list("1".repeat(64)))).isTrue()
        assertThat(bundled(list("2".repeat(64)))).isFalse()
    }
}
