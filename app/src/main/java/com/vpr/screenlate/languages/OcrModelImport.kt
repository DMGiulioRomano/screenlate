package com.vpr.screenlate.languages

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.ModelInstaller
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What became of a file picked as a recognition model. */
sealed interface ModelImport {
    /**
     * [entry]'s model is installed. [languages] are the codes of the languages that read with it, [missing] the models it
     * requires that are not installed.
     */
    data class Installed(val entry: CatalogEntry, val languages: List<String>, val missing: List<CatalogEntry>) : ModelImport

    /** A Yomitan dictionary. */
    data object Dictionary : ModelImport

    /** Named or sized like [entry]'s file, with other content: damaged, incomplete or another version. */
    data class Altered(val entry: CatalogEntry, val sha256: String) : ModelImport

    /** No model of the catalog; [sha256] is null for a file larger than all of them. */
    data class Unknown(val sha256: String?) : ModelImport

    /** The file could not be read or the model not written. */
    data class Failed(val error: String?) : ModelImport
}

/**
 * Installs recognition models from files the user picks: only those of the catalog, told by their SHA-256 and installed
 * with the checks of a download ([ModelInstaller]).
 */
class OcrModelImport @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: DictionaryCatalog,
    private val store: OcrModelStore,
    private val installer: ModelInstaller,
) {
    suspend fun import(uri: Uri): ModelImport = withContext(Dispatchers.IO) {
        // Copies an import the app died in left behind.
        context.cacheDir.listFiles { file -> file.name.startsWith(COPY_PREFIX) }?.forEach { it.delete() }
        importModel(
            name = runCatching { displayName(uri) }.getOrNull().orEmpty(),
            // A model the app carries counts in its version too, when a newer catalog was fetched.
            entries = (catalog.local() + catalog.shipped.values).distinctBy { it.id to it.sha256 },
            open = { context.contentResolver.openInputStream(uri) },
            copy = File(context.cacheDir, COPY_PREFIX + UUID.randomUUID()),
            hasModel = { store.model(it) != null },
            install = installer::install,
        )
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private companion object {
        const val COPY_PREFIX = "ocr-model-import-"
    }
}

/**
 * Reads the file called [name] through [open] into [copy], which is deleted afterwards, and has [install] take it when it
 * is a model of [entries]. No more than the largest model is read.
 */
internal suspend fun importModel(
    name: String,
    entries: List<CatalogEntry>,
    open: () -> InputStream?,
    copy: File,
    hasModel: (id: String) -> Boolean,
    install: suspend (entry: CatalogEntry, file: File) -> Unit,
): ModelImport = try {
    val models = entries.filter { it.isModel }
    val whole = (open() ?: return ModelImport.Failed(null)).use { copyUpTo(it, copy, models.maxOfOrNull { model -> model.downloadSize } ?: 0) }
    val sha256 = if (whole) OcrModelStore.sha256(copy) else null
    val same = models.filter { sha256 != null && it.sha256.equals(sha256, ignoreCase = true) }
    val entry = same.firstOrNull()
    val altered = if (sha256 == null) null else likeModel(models, name, copy.length())
    when {
        entry != null -> {
            install(entry, copy)
            val missing = entry.requires.filterNot(hasModel).mapNotNull { id ->
                models.filter { it.model == id }.let { its -> its.firstOrNull { it.sourceLanguage == entry.sourceLanguage } ?: its.firstOrNull() }
            }
            ModelImport.Installed(entry, same.map { it.sourceLanguage }.distinct(), missing)
        }
        isDictionary(copy) -> ModelImport.Dictionary
        sha256 != null && altered != null -> ModelImport.Altered(altered, sha256)
        else -> ModelImport.Unknown(sha256)
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("OcrModelImport", "Importing a recognition model failed", e.redacted())
    ModelImport.Failed(e.message)
} finally {
    copy.delete()
}

/** Copies [input] to [target]; false when it has more than [limit] bytes, of which not much more is then copied. */
private suspend fun copyUpTo(input: InputStream, target: File, limit: Long): Boolean {
    var copied = 0L
    target.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) return true
            output.write(buffer, 0, read)
            copied += read
            if (copied > limit) return false
        }
    }
}

/** The model of [models] whose file has [size] bytes or is called [name], also as a browser numbers a second download. */
private fun likeModel(models: List<CatalogEntry>, name: String, size: Long): CatalogEntry? {
    val plain = name.replace(Regex("""\s*\(\d+\)(?=\.[^.]*$|$)"""), "")
    return models.firstOrNull { size > 0 && it.downloadSize == size }
        ?: models.firstOrNull { it.downloadUrl.substringBefore('?').substringAfterLast('/').equals(plain, ignoreCase = true) }
}

/** Whether [file], or the start of an archive that is not all there, holds the index of a Yomitan dictionary. */
private fun isDictionary(file: File): Boolean = runCatching {
    ZipInputStream(file.inputStream().buffered()).use { zip -> generateSequence { zip.nextEntry }.any { it.name == "index.json" } }
}.getOrDefault(false)
