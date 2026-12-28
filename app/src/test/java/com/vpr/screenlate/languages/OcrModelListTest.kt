package com.vpr.screenlate.languages

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import java.util.UUID
import org.junit.Test

class OcrModelListTest {
    private fun model(source: String, model: String, engine: String, size: Long, recommended: Boolean = false, requires: List<String> = emptyList()) =
        CatalogEntry(
            id = "$source-$model", title = model, declaredCategory = CatalogCategory.OCR_MODEL, sourceLanguage = source,
            model = model, engine = engine, version = "1", sha256 = "ab", recommended = recommended, requires = requires,
            downloadUrl = "https://example.org/$model", downloadSize = size,
        )

    private val entries = listOf(
        model("en", "tesseract-fast-eng", "tesseract", 2),
        model("en", "paddle-detector", "paddle", 5),
        model("en", "paddle-latin", "paddle", 10, requires = listOf("paddle-detector")),
        model("de", "paddle-detector", "paddle", 5),
        model("de", "paddle-latin", "paddle", 10, recommended = true, requires = listOf("paddle-detector")),
        model("de", "tesseract-fast-deu", "tesseract", 2),
        model("ru", "tesseract-fast-rus", "tesseract", 3, recommended = true),
        model("ru", "onnx-rus", "onnx", 4),
    )
    private val engines = setOf("tesseract", "paddle")

    private fun lists(
        installed: Map<String, Long> = emptyMap(),
        chosen: Map<Language, String> = emptyMap(),
        tasks: List<ImportTask> = emptyList(),
        turnedOn: List<Language> = listOf(Language.JAPANESE, Language.ENGLISH, Language.GERMAN, Language.RUSSIAN),
    ) = ocrModelLists(turnedOn, entries, installed, chosen, engines, tasks).associateBy { it.language }

    @Test
    fun `a language lists the usable catalog models without the detector`() {
        val lists = lists()
        assertThat(lists.getValue(Language.JAPANESE).options).isEmpty()
        assertThat(lists.getValue(Language.ENGLISH).options.map { it.id })
            .containsExactly("tesseract-fast-eng", "paddle-latin").inOrder()
        assertThat(lists.getValue(Language.RUSSIAN).options.map { it.id }).containsExactly("tesseract-fast-rus")

        assertThat(lists.getValue(Language.ENGLISH).options.filter { it.recommended }).isEmpty()
        assertThat(lists.getValue(Language.GERMAN).options.filter { it.recommended }.map { it.id }).containsExactly("paddle-latin")
        assertThat(lists.values.mapNotNull { it.active }).isEmpty()
    }

    @Test
    fun `a model installs from the app when it carries it with the models it requires`() {
        fun option(vararg carried: String) = ocrModelLists(
            listOf(Language.GERMAN),
            entries.map { if (it.model in carried) it.copy(downloadUrl = "asset:///bundled/${it.model}.zip") else it },
            emptyMap(), emptyMap(), engines, emptyList(),
        ).single().options.first { it.id == "paddle-latin" }

        assertThat(option("paddle-latin", "paddle-detector").bundled).isTrue()
        assertThat(option("paddle-latin").bundled).isFalse()
        assertThat(option().bundled).isFalse()
        // Nothing is left to install.
        assertThat(lists(mapOf("paddle-latin" to 1L, "paddle-detector" to 1L)).getValue(Language.GERMAN).options.first { it.installed }.bundled).isFalse()
    }

    @Test
    fun `a model that is neither installed nor carried is only named with the files to import`() {
        val carried = setOf("tesseract-fast-deu")
        fun german(installed: Map<String, Long>) = ocrModelLists(
            listOf(Language.GERMAN),
            entries.map { if (it.model in carried) it.copy(downloadUrl = "asset:///bundled/${it.model}.traineddata") else it },
            installed, emptyMap(), engines, emptyList(),
        ).single()

        assertThat(german(emptyMap()).shown.map { it.id }).containsExactly("tesseract-fast-deu")
        assertThat(german(emptyMap()).importable.map { it.id }).containsExactly("de-paddle-latin", "de-paddle-detector").inOrder()
        // An imported model that lacks its detector can be deleted; only the detector is still to import.
        val withoutDetector = german(mapOf("paddle-latin" to 10L))
        assertThat(withoutDetector.shown.map { it.id }).containsExactly("paddle-latin", "tesseract-fast-deu").inOrder()
        assertThat(withoutDetector.importable.map { it.fileName }).containsExactly("paddle-detector")
        assertThat(german(mapOf("paddle-latin" to 10L, "paddle-detector" to 5L)).importable).isEmpty()
    }

    @Test
    fun `without a choice, or with ml kit chosen before it went, a language reads with its default model`() {
        val installed = mapOf("paddle-detector" to 6L, "paddle-latin" to 11L, "tesseract-fast-eng" to 2L)
        assertThat(lists(installed).getValue(Language.ENGLISH).active?.id).isEqualTo("paddle-latin")
        assertThat(lists(installed, chosen = mapOf(Language.ENGLISH to "mlkit")).getValue(Language.ENGLISH).active?.id).isEqualTo("paddle-latin")
        // The model without the detector it requires cannot read.
        assertThat(lists(installed - "paddle-detector").getValue(Language.ENGLISH).active?.id).isEqualTo("tesseract-fast-eng")
    }

    @Test
    fun `a missing model comes with the models it requires`() {
        val latin = lists().getValue(Language.ENGLISH).options.single { it.id == "paddle-latin" }
        assertThat(latin.installed).isFalse()
        assertThat(latin.missing.map { it.id }).containsExactly("en-paddle-latin", "en-paddle-detector").inOrder()
        assertThat(latin.bytes).isEqualTo(15)

        val withDetector = lists(installed = mapOf("paddle-detector" to 6)).getValue(Language.ENGLISH).options.single { it.id == "paddle-latin" }
        assertThat(withDetector.missing.map { it.id }).containsExactly("en-paddle-latin")
        assertThat(withDetector.bytes).isEqualTo(10)

        val task = ImportTask(UUID.randomUUID(), "x", ImportTask.State.IMPORTING, 40, emptyList(), null, catalogEntry = "en-paddle-detector")
        assertThat(lists(tasks = listOf(task)).getValue(Language.ENGLISH).options.single { it.id == "paddle-latin" }.percent).isEqualTo(40)
        val done = task.copy(state = ImportTask.State.SUCCEEDED)
        assertThat(lists(tasks = listOf(done)).getValue(Language.ENGLISH).options.single { it.id == "paddle-latin" }.installing).isFalse()
    }

    @Test
    fun `the active model cannot be deleted and a shared one goes for every language listing it`() {
        val installed = mapOf("paddle-detector" to 6L, "paddle-latin" to 11L, "tesseract-fast-eng" to 2L, "tesseract-fast-deu" to 2L)
        val english = mapOf(Language.ENGLISH to "tesseract-fast-eng")

        // German reads with the Paddle model by default, so nobody can delete it.
        val inUse = lists(installed, chosen = english).getValue(Language.ENGLISH).options
            .single { it.id == "paddle-latin" }
        assertThat(inUse.installed).isTrue()
        assertThat(inUse.bytes).isEqualTo(11)
        assertThat(inUse.deletion).isEqualTo(ModelDeletion.InUse(listOf(Language.GERMAN)))

        // German chose another model: deleting this one from English's list takes it from German too.
        val free = lists(installed, chosen = english + (Language.GERMAN to "tesseract-fast-deu"))
        assertThat(free.getValue(Language.ENGLISH).options.single { it.id == "paddle-latin" }.deletion)
            .isEqualTo(ModelDeletion.Allowed(listOf(Language.GERMAN)))
        assertThat(free.getValue(Language.ENGLISH).active?.id).isEqualTo("tesseract-fast-eng")
        assertThat(free.getValue(Language.ENGLISH).options.single { it.id == "tesseract-fast-eng" }.deletion)
            .isEqualTo(ModelDeletion.InUse(listOf(Language.ENGLISH)))
        assertThat(free.getValue(Language.RUSSIAN).options.single().deletion).isEqualTo(ModelDeletion.None)

        // Without a choice English reads with the Paddle model, and its other one is free.
        assertThat(lists(installed).getValue(Language.ENGLISH).options.single { it.id == "tesseract-fast-eng" }.deletion)
            .isEqualTo(ModelDeletion.Allowed(emptyList()))
    }

    @Test
    fun `the detector goes with the last model that requires it`() {
        val latin = listOf(
            model("en", "paddle-latin", "paddle", 10, requires = listOf("paddle-detector")),
            model("ru", "paddle-cyrillic", "paddle", 10, requires = listOf("paddle-detector")),
            model("en", "paddle-detector", "paddle", 5),
        )
        assertThat(modelsToDelete("paddle-latin", latin, listOf("paddle-latin", "paddle-detector")))
            .containsExactly("paddle-latin", "paddle-detector").inOrder()
        assertThat(modelsToDelete("paddle-latin", latin, listOf("paddle-latin", "paddle-cyrillic", "paddle-detector")))
            .containsExactly("paddle-latin")
        assertThat(modelsToDelete("tesseract-fast-eng", entries, listOf("tesseract-fast-eng", "paddle-detector")))
            .containsExactly("tesseract-fast-eng")
    }
}
