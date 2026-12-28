package com.vpr.screenlate.dictionary.api.catalog

import android.content.Context
import com.vpr.screenlate.core.common.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A file the app carries in `assets/bundled/`, which the build downloads from [url] and checks against [sha256]
 * (`DownloadAssetsTask`).
 *
 * @property file its name there. A dictionary's starts with the number that orders the install (see
 *   [com.vpr.screenlate.dictionary.api.imports.BundledDictionaries]).
 * @property entry the id of its catalog entry.
 * @property title the title of the dictionary the app builds from the file ([CatalogEntry.build]); any other archive
 *   names its own in `index.json`.
 * @property formerTitles titles of the same dictionary before upstream renamed it: a copy installed then is one too.
 */
@Serializable
data class BundledFile(
    val file: String,
    val entry: String,
    val url: String,
    val sha256: String,
    val title: String? = null,
    val formerTitles: List<String> = emptyList(),
) {
    /** The file's path in the assets. */
    val path: String get() = "$DIRECTORY/$file"

    val assetUrl: String get() = ASSET_URL_PREFIX + path

    private companion object {
        const val DIRECTORY = "bundled"
    }
}

/** The dictionaries and recognition models the app carries, as `catalog/bundled.json` lists them. */
@Serializable
data class BundledFiles(
    val dictionaries: List<BundledFile> = emptyList(),
    val models: List<BundledFile> = emptyList(),
) {
    /**
     * [catalog] with the entries the app carries installed from its assets, without a network. An entry that asks for
     * another file than the carried one (another checksum) keeps its own address; a model several languages share comes
     * from the assets for each of them.
     */
    fun applyTo(catalog: Catalog): Catalog {
        if (dictionaries.isEmpty() && models.isEmpty()) return catalog
        val byEntry = dictionaries.associateBy { it.entry }
        val byChecksum = models.associateBy { it.sha256 }
        return catalog.copy(
            entries = catalog.entries.map { entry ->
                val file = if (entry.isModel) byChecksum[entry.sha256] else byEntry[entry.id]
                if (file == null || (entry.sha256 ?: file.sha256) != file.sha256) {
                    entry
                } else {
                    entry.copy(downloadUrl = file.assetUrl, resolveLatest = false)
                }
            },
        )
    }

    companion object {
        private const val TAG = "BundledFiles"
        private const val ASSET = "catalog/bundled.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): BundledFiles = json.decodeFromString<BundledFiles>(text)

        /** The list in the app's assets; empty when it cannot be read. */
        fun read(context: Context): BundledFiles =
            runCatching { context.assets.open(ASSET).use { parse(it.readBytes().decodeToString()) } }
                .onFailure { Log.w(TAG, "The list of bundled files is unreadable: ${it.javaClass.simpleName}") }
                .getOrDefault(BundledFiles())
    }
}
