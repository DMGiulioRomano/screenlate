package com.vpr.screenlate.dictionary.api.imports

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.dictionary.api.catalog.ASSET_URL_PREFIX
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_CANCELLED
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_DELETE_FILE
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_ENTRY_ID
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_ERROR
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_FREE_BYTES
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_INTERRUPTED
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_NAME
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_NEEDED_BYTES
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_PATH
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_PAUSED
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_PERCENT
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_REPLACE_ID
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_REQUEUED
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_RESUMABLE
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_SELECTED
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_SIZE
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_SOURCE
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_STAGE
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_TITLES
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_URI
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.KEY_URL
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_BUNDLED
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_FILE
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_MODEL
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_URL
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_YOMITAN_BACKUP
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.STAGE_CHECK
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.STAGE_CONVERT
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.STAGE_WAIT
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import com.vpr.screenlate.core.common.Base64Compat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** State of one queued, running or finished import as shown in the UI. */
data class ImportTask(
    val id: UUID,
    val name: String,
    val state: State,
    /** Progress of a download, conversion or multi-dictionary import in percent; null when unknown. */
    val percent: Int?,
    val titles: List<String>,
    val error: String?,
    /** Set when a collection import did not start because the storage cannot hold it. */
    val shortage: CollectionSpacePlan.NotEnough? = null,
    /** Set when the import stopped because the app died during it again after it was started over. */
    val interrupted: Boolean = false,
    /**
     * Set on an [interrupted] install of the bundled dictionaries: none runs again until the app is updated or the user
     * starts one ([BundledDictionaries.resumeInstall]).
     */
    val paused: Boolean = false,
    /** The worker's source kind, independent of the displayed archive or dictionary name. */
    val source: String? = null,
    /** Catalog language and entry, kept independently of changing progress names. */
    val language: String? = null,
    val catalogEntry: String? = null,
    /** Set on a failed install of a file the app carries; [DictionaryImports.resume] starts it again. */
    val resumable: Boolean = false,
) {
    enum class State { QUEUED, CHECKING_SPACE, CONVERTING, IMPORTING, SUCCEEDED, FAILED }

    val finished: Boolean get() = state == State.SUCCEEDED || state == State.FAILED

    /** The [name] to show: see [shownImportName]. The bundled install is named after the entry it is at. */
    fun shownName(entries: List<CatalogEntry>, locale: Locale = Locale.getDefault()): String {
        val entry = catalogEntry ?: entries.takeIf { source == SOURCE_BUNDLED }?.firstOrNull { it.title == name }?.id
        return shownImportName(name, entry, entries, locale)
    }
}

/**
 * The install of a catalog entry is named after the entry's own title, which other code matches; the user sees the
 * entry's display title, as the screens list it. Files keep their [name].
 */
fun shownImportName(name: String, entryId: String?, entries: List<CatalogEntry>, locale: Locale = Locale.getDefault()): String =
    entryId?.let { id -> entries.firstOrNull { it.id == id && it.title == name } }?.displayTitle(locale) ?: name

/**
 * Queues dictionary imports on WorkManager and reports their progress. The tasks are on two chains; their import steps
 * run one at a time ([importing]).
 */
@Singleton
class DictionaryImports @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storage: DictionaryStorage,
    private val preferences: DataStore<Preferences>,
) {
    private val workManager get() = WorkManager.getInstance(context)

    /** The queue position of the last enqueued import; see [ORDER_TAG_PREFIX]. */
    private val lastOrder = AtomicLong()

    /** Import workers running in this process; a cancelled one runs on until its current step returns. */
    private val running = MutableStateFlow(0)

    /** Whether an import of this process removed what earlier processes left behind; see the worker. */
    @Volatile
    internal var leftoversRemoved = false

    /** Running imports of this process that [cancel] stops. */
    private val runs = CancellableRuns()

    /** Held while a task is queued, so that the next one sees it; see [queue]. */
    private val queueing = Mutex()

    /** Held by the import step of a task; see [importing]. */
    private val importLock = Mutex()

    /** Imports in the order they were queued; cancelled and dismissed ones are left out. */
    val tasks: Flow<List<ImportTask>> = combine(
        workManager.getWorkInfosByTagFlow(TAG),
        // Every settings write emits; the tasks change only with these.
        preferences.data.map { TaskMarks(it[CANCELLED].orEmpty(), it[DISMISSED].orEmpty()) }.distinctUntilChanged(),
    ) { infos, marks -> importTasks(infos, marks.cancelled, marks.dismissed) }

    private data class TaskMarks(val cancelled: Set<String>, val dismissed: Set<String>)

    /**
     * Installs bundled dictionaries that are not installed yet; returns the task's id (or an already-queued bundled
     * task's id that has not started reading pending assets yet). Cheap when there is nothing to do or the install
     * is paused ([BundledDictionaries.pauseUntilUpdate]).
     */
    suspend fun installBundled(): UUID = queue {
        val cancelled = preferences.data.first()[CANCELLED].orEmpty()
        val queued = queuedBundledWork(workManager.getWorkInfosByTagFlow(TAG).first(), cancelled)
        queued?.id?.also { Log.i(LOG_TAG, "Task $it ($SOURCE_BUNDLED) is queued already") }
            ?: add(workDataOf(KEY_SOURCE to SOURCE_BUNDLED), name = "")
    }

    /** Returns once the task [id] has finished, failed or been cancelled or removed. */
    suspend fun awaitFinished(id: UUID) {
        workManager.getWorkInfoByIdFlow(id).first { it == null || it.state.isFinished }
    }

    /**
     * File names of the archives that queued imports still need; null when an import queued by an older app version,
     * which does not name its archive, may need one.
     */
    internal suspend fun archivesInUse(): Set<String>? = archivesInUse(workManager.getWorkInfosByTagFlow(TAG).first())

    /** Copies the archive behind [uri] into app storage and queues its import. */
    suspend fun importFrom(uri: Uri) {
        val name = displayName(uri)
        importFile(copy(uri), name, deleteAfter = true)
    }

    /** Dictionaries listed in a Yomitan collection export ("Export dictionary collection"); reads its start only. */
    suspend fun scanCollection(uri: Uri): List<CollectionDictionary> = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
        input.use { YomitanBackup.scan(it) }
    }

    /**
     * Queues the conversion and import of the chosen dictionaries of a collection export. The file is read where
     * it is when the app may keep access to it, which saves copying gigabytes; otherwise it is copied first.
     */
    suspend fun importCollection(uri: Uri, titles: Set<String>) {
        val name = displayName(uri)
        val size = withContext(Dispatchers.IO) { size(uri) }
        val kept = runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        Log.i(LOG_TAG, "Collection of ${size shr 20} MB, ${titles.size} dictionaries chosen; access kept: $kept")
        val source = if (kept) KEY_URI to uri.toString() else KEY_PATH to copy(uri).absolutePath
        enqueue(
            workDataOf(
                KEY_SOURCE to SOURCE_YOMITAN_BACKUP,
                source,
                KEY_NAME to name,
                KEY_SELECTED to titles.toTypedArray(),
                KEY_SIZE to size,
            ),
            name = name,
        )
    }

    private fun size(uri: Uri): Long =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
        } ?: -1L

    private suspend fun copy(uri: Uri): File {
        val target = storage.newArchiveFile()
        val started = System.currentTimeMillis()
        try {
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open $uri")
                input.use { target.outputStream().use(it::copyTo) }
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Copying the picked file failed after ${target.length() shr 10} KB", e)
            target.delete()
            throw e
        }
        Log.i(LOG_TAG, "Copied the picked file, ${target.length() shr 10} KB, in ${System.currentTimeMillis() - started} ms")
        return target
    }

    suspend fun importFile(archive: File, name: String, deleteAfter: Boolean) = enqueue(
        workDataOf(
            KEY_SOURCE to SOURCE_FILE,
            KEY_PATH to archive.absolutePath,
            KEY_NAME to name,
            KEY_DELETE_FILE to deleteAfter,
        ),
        name = name,
    )

    /**
     * Installs the dictionary of [entry], which the app carries ([CatalogEntry.isBundled]). It takes the place of the
     * installed dictionary with the id [replaces], with its position and switch, or else of one with its title. An
     * install of the same entry is queued once; see [enqueueInstall].
     */
    suspend fun install(entry: CatalogEntry, replaces: Long? = null) = enqueueInstall(SOURCE_URL, entry, replaces)

    /** Installs an on-device recognition model the app carries ([CatalogEntry.isModel]), once; see [enqueueInstall]. */
    suspend fun installModel(entry: CatalogEntry) = enqueueInstall(SOURCE_MODEL, entry, replaces = null)

    /** Removes the finished task [id] from [tasks]. */
    suspend fun dismiss(id: UUID) {
        Log.i(LOG_TAG, "Task $id dismissed")
        preferences.edit { it[DISMISSED] = it[DISMISSED].orEmpty() + id.toString() }
    }

    /**
     * Queues the failed install [id] ([ImportTask.resumable]) again. The failed task leaves [tasks].
     */
    suspend fun resume(id: UUID) {
        queue {
            val info = workManager.getWorkInfoByIdFlow(id).first()
            // A second tap finds it resumed.
            val dismissed = id.toString() in preferences.data.first()[DISMISSED].orEmpty()
            if (info != null && info.outputData.getBoolean(KEY_RESUMABLE, false) && !dismissed) resumeQueued(info)
        }
    }

    /** Queues the failed install [info] again and dismisses it; see [resume]. Needs [queueing] held. */
    private suspend fun resumeQueued(info: WorkInfo): UUID {
        val data = Data.Builder().putAll(info.outputData.keyValueMap.filterKeys { it in RESUME_KEYS }).build()
        preferences.edit { it[DISMISSED] = it[DISMISSED].orEmpty() + info.id.toString() }
        Log.i(LOG_TAG, "Task ${info.id} resumed")
        return add(
            data,
            name = data.getString(KEY_NAME).orEmpty(),
            language = info.tagValue(LANGUAGE_TAG_PREFIX),
            entryId = info.tagValue(ENTRY_TAG_PREFIX),
        )
    }

    /**
     * Cancels the task [id] only; the imports queued after it go on. A queued task ends without running when its turn
     * comes, a running one stops at its next step (the engine's import of an archive runs to its end, and its result
     * is dropped). The task leaves [tasks] at once. Kept in the settings file, as the process may die before the task
     * ends.
     */
    suspend fun cancel(id: UUID) {
        Log.i(LOG_TAG, "Task $id cancelled by the user")
        preferences.edit { it[CANCELLED] = it[CANCELLED].orEmpty() + id.toString() }
        runs.cancel(id)
    }

    /** Cancels [id] and waits for its running step before its language's files are deleted. */
    suspend fun cancelAndAwait(id: UUID) {
        cancel(id)
        runs.cancelAndJoin(id)
    }

    /** Whether the user cancelled the task [id]. */
    internal suspend fun isCancelled(id: UUID): Boolean = id.toString() in preferences.data.first()[CANCELLED].orEmpty()

    /** Forgets the cancel of the task [id], which has ended. */
    internal suspend fun forgetCancel(id: UUID) {
        preferences.edit { prefs ->
            val ids = prefs[CANCELLED].orEmpty()
            if (id.toString() in ids) prefs[CANCELLED] = ids - id.toString()
        }
    }

    /**
     * Forgets the cancels of tasks that ended without seeing them (cancelled just as they finished), and the stops of
     * tasks that ended without forgetting them (the process died first).
     */
    internal suspend fun forgetEnded() {
        val works = workManager.getWorkInfosByTagFlow(TAG).first()
        val unfinished = works.filterNot { it.state.isFinished }.mapTo(hashSetOf()) { it.id.toString() }
        val known = works.mapTo(hashSetOf()) { it.id.toString() }
        preferences.edit { prefs ->
            val ids = prefs[CANCELLED].orEmpty()
            if (ids.any { it !in unfinished }) {
                Log.i(LOG_TAG, "Forgot ${ids.count { it !in unfinished }} cancels of ended tasks")
                prefs[CANCELLED] = ids.filterTo(hashSetOf()) { it in unfinished }
            }
            val stops = readStops(prefs[STOPPED].orEmpty())
            if (stops.keys.any { it !in unfinished }) prefs[STOPPED] = writeStops(stops.filterKeys { it in unfinished })
            val ends = prefs[ENDED].orEmpty()
            if (ends.any { endId(it) !in unfinished }) prefs[ENDED] = unfinishedEnds(ends, unfinished)
            if (prefs[RETRIES] != null) prefs.remove(RETRIES)
            // Dismissed tasks stay out of the list until WorkManager prunes their work.
            val dismissed = prefs[DISMISSED].orEmpty()
            if (dismissed.any { it !in known }) prefs[DISMISSED] = dismissed.filterTo(hashSetOf()) { it in known }
        }
    }

    /**
     * Records that WorkManager stopped the running task [id]: the system (a time limit, power saving) runs it again
     * later, and that run does not count as one after the app died. A task cancelled by [cancelAll] does not run again.
     */
    internal suspend fun markStopped(id: UUID) {
        preferences.edit { prefs ->
            val stops = readStops(prefs[STOPPED].orEmpty())
            prefs[STOPPED] = writeStops(stops + (id.toString() to (stops[id.toString()] ?: 0) + 1))
        }
    }

    /** Takes back one [markStopped] of the task [id], which waited for another import meanwhile. */
    internal suspend fun unmarkStopped(id: UUID) {
        preferences.edit { prefs ->
            val stops = readStops(prefs[STOPPED].orEmpty())
            val count = stops[id.toString()] ?: return@edit
            prefs[STOPPED] = writeStops(if (count > 1) stops + (id.toString() to count - 1) else stops - id.toString())
        }
    }

    /**
     * Counts none of the [runs] of the task [id] before this one as one the app died in: the task has got further since,
     * so whatever ended them does not end it again.
     */
    internal suspend fun forgiveRuns(id: UUID, runs: Int) {
        if (runs <= 0) return
        preferences.edit { prefs -> prefs[STOPPED] = writeStops(forgiven(readStops(prefs[STOPPED].orEmpty()), id, runs)) }
    }

    /** How often WorkManager stopped the task [id] while it ran; see [markStopped]. */
    internal suspend fun stopsOf(id: UUID): Int = readStops(preferences.data.first()[STOPPED].orEmpty())[id.toString()] ?: 0

    /** Forgets the stops of the task [id], which has ended. */
    internal suspend fun forgetStops(id: UUID) {
        preferences.edit { prefs ->
            val stops = readStops(prefs[STOPPED].orEmpty())
            if (id.toString() in stops) prefs[STOPPED] = writeStops(stops - id.toString())
        }
    }

    /**
     * Records that the task [id] ended with [output]. WorkManager drops the result of a worker it stops at that moment
     * and runs the task again: that run ends with the same output ([endOf]) instead of doing the work again. Records of
     * tasks that have finished meanwhile are dropped.
     */
    internal suspend fun recordEnd(id: UUID, output: Data) {
        val unfinished = workManager.getWorkInfosByTagFlow(TAG).first().filterNot { it.state.isFinished }
            .mapTo(hashSetOf()) { it.id.toString() }
        preferences.edit { prefs -> prefs[ENDED] = recordedEnds(prefs[ENDED].orEmpty(), id, output, unfinished) }
    }

    /** The output the task [id] ended with in a run whose result WorkManager dropped; see [recordEnd]. */
    internal suspend fun endOf(id: UUID): Data? = endIn(preferences.data.first()[ENDED].orEmpty(), id)

    /**
     * Runs the worker [block] of the task [id] so that [cancel] stops it; returns null when it did. A stop by
     * WorkManager ([cancelAll], the system) still ends the worker as a cancellation.
     */
    internal suspend fun <T> cancellable(id: UUID, block: suspend () -> T): T? = runs.run(id, { isCancelled(id) }, block)

    /**
     * Cancels every queued and running import and returns once the running one has stopped, so nothing it was
     * writing lands later; the cancelled tasks are removed from [tasks].
     */
    suspend fun cancelAll() {
        Log.i(LOG_TAG, "Cancelling all tasks, ${running.value} running")
        val started = System.currentTimeMillis()
        workManager.cancelAllWorkByTag(TAG).await()
        running.first { it == 0 }
        workManager.pruneWork().await()
        preferences.edit {
            it.remove(CANCELLED)
            it.remove(STOPPED)
            it.remove(ENDED)
            it.remove(RETRIES)
        }
        Log.i(LOG_TAG, "All tasks cancelled in ${System.currentTimeMillis() - started} ms")
    }

    /** Waits for the current import's commit and delays further commits while [block] replaces installed files. */
    suspend fun <T> withImportsPaused(block: suspend () -> T): T = importLock.withLock { block() }

    /** Runs a worker's [block], counted for [cancelAll]. */
    internal suspend fun <T> tracked(block: suspend () -> T): T {
        running.update { it + 1 }
        try {
            return block()
        } finally {
            running.update { it - 1 }
        }
    }

    /**
     * Runs the import step [block] of a task once no other task imports; [onWait] runs first when it has to wait.
     * The native importer needs a lot of memory and imports one archive at a time.
     */
    internal suspend fun <T> importing(onWait: suspend () -> Unit, block: suspend () -> T): T {
        if (!importLock.tryLock()) {
            onWait()
            importLock.lock()
        }
        try {
            return block()
        } finally {
            importLock.unlock()
        }
    }

    /** Runs [block], which queues tasks, after the tasks being queued; leaving a screen does not stop it. */
    private suspend fun <T> queue(block: suspend () -> T): T = withContext(NonCancellable) { queueing.withLock { block() } }

    private suspend fun enqueue(data: Data, name: String): UUID = queue { add(data, name) }

    /**
     * Queues the install of [entry] unless a task of the same entry ([downloadKey]) has not finished: its id is
     * returned then. One that failed and is still listed leaves [tasks].
     */
    private suspend fun enqueueInstall(source: String, entry: CatalogEntry, replaces: Long?): UUID {
        require(entry.isBundled) { "${entry.id} is not in the app" }
        val data = workDataOf(
            KEY_SOURCE to source,
            KEY_URL to entry.downloadUrl,
            KEY_NAME to entry.title,
            KEY_REPLACE_ID to (replaces ?: -1L),
            KEY_ENTRY_ID to entry.id,
        )
        return queue {
            val marks = preferences.data.first()
            val works = workManager.getWorkInfosByTagFlow(TAG).first()
            val same = sameDownload(works, downloadKey(data), marks[CANCELLED].orEmpty(), marks[DISMISSED].orEmpty())
            if (same != null && !same.state.isFinished) {
                same.id.also { Log.i(LOG_TAG, "Task $it is queued already") }
            } else {
                same?.let { failed -> preferences.edit { it[DISMISSED] = it[DISMISSED].orEmpty() + failed.id.toString() } }
                add(data, name = entry.title, language = entry.sourceLanguage, entryId = entry.id)
            }
        }
    }

    /**
     * Queues an import at the end of the chain with fewer unfinished tasks ([leastLoadedChain]). Needs [queueing] held.
     */
    private suspend fun add(
        data: Data,
        name: String,
        language: String? = null,
        entryId: String? = null,
    ): UUID {
        val source = data.getString(KEY_SOURCE).orEmpty()
        val chain = leastLoadedChain(workManager.getWorkInfosByTagFlow(TAG).first(), preferences.data.first()[CANCELLED].orEmpty())
        val request = OneTimeWorkRequestBuilder<DictionaryImportWorker>()
            .setInputData(data)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputMerger(OwnInputMerger::class.java)
            .addTag(TAG)
            .addTag(NAME_TAG_PREFIX + name)
            .addTag(SOURCE_TAG_PREFIX + source)
            .addTag(CHAIN_TAG_PREFIX + chain)
            .apply {
                if (language != null && entryId != null) {
                    addTag(LANGUAGE_TAG_PREFIX + language)
                    addTag(ENTRY_TAG_PREFIX + entryId)
                }
                downloadKey(data)?.let { addTag(DOWNLOAD_TAG_PREFIX + it) }
            }
            .addTag(ORDER_TAG_PREFIX + lastOrder.updateAndGet { maxOf(it + 1, System.currentTimeMillis()) })
            // Empty for imports that make their own temporary archive; see archivesInUse.
            .addTag(ARCHIVE_TAG_PREFIX + data.getString(KEY_PATH)?.let { File(it).name }.orEmpty())
            .build()
        // Awaited, so that the next task queued sees this one.
        workManager.enqueueUniqueWork(QUEUES[chain], ExistingWorkPolicy.APPEND_OR_REPLACE, request).await()
        Log.i(LOG_TAG, "Task ${request.id} ($source) queued on chain $chain")
        return request.id
    }

    private suspend fun displayName(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
    }

    internal companion object {
        const val TAG = "dictionary-import"
        private const val LOG_TAG = "DictionaryImports"
        const val NAME_TAG_PREFIX = "dictionary-import-name:"
        const val SOURCE_TAG_PREFIX = "dictionary-import-source:"
        const val LANGUAGE_TAG_PREFIX = "dictionary-import-language:"
        const val ENTRY_TAG_PREFIX = "dictionary-import-entry:"

        /** Followed by a number that grows with every enqueued import; work ids are random. */
        const val ORDER_TAG_PREFIX = "dictionary-import-order:"

        /** Followed by the file name of the archive the import reads, or nothing. */
        const val ARCHIVE_TAG_PREFIX = "dictionary-import-archive:"

        /** Followed by what the task installs ([downloadKey]); on the installs of catalog entries only. */
        const val DOWNLOAD_TAG_PREFIX = "dictionary-import-download:"

        /** Followed by the index of the task's chain in [QUEUES]; tasks queued without one are on the first. */
        const val CHAIN_TAG_PREFIX = "dictionary-import-chain:"

        /** The chains of tasks, each run one task after another; see [add]. */
        val QUEUES = listOf("dictionary-imports", "dictionary-imports-2")

        /** Ids of the tasks the user cancelled that have not ended yet. */
        val CANCELLED = stringSetPreferencesKey("dictionary_imports_cancelled")

        /**
         * Runs of each unfinished task that do not count as runs the app died in, as `id=count`: WorkManager stopped
         * them, or they were waiting for another import; see [markStopped].
         */
        val STOPPED = stringSetPreferencesKey("dictionary_imports_stopped")

        /**
         * Outputs of tasks that ended, as `id=` and the output's bytes in Base64, kept until their works have finished;
         * see [recordEnd].
         */
        val ENDED = stringSetPreferencesKey("dictionary_imports_ended")

        /** Retries of each unfinished download as earlier versions kept them, as `id=count`; removed when found. */
        val RETRIES = stringSetPreferencesKey("dictionary_imports_retries")

        /** Ids of finished tasks the user dismissed or resumed, kept out of [tasks]. */
        val DISMISSED = stringSetPreferencesKey("dictionary_imports_dismissed")

        /** Sources whose tasks install a catalog entry; see [ImportTask.resumable]. */
        val DOWNLOAD_SOURCES = setOf(SOURCE_URL, SOURCE_MODEL)

        /** What a failed install keeps in its output to be queued again; see [resume]. */
        val RESUME_KEYS = listOf(KEY_SOURCE, KEY_URL, KEY_NAME, KEY_REPLACE_ID, KEY_ENTRY_ID)

        /** Reads [STOPPED]; entries that do not parse are dropped. */
        fun readStops(entries: Set<String>): Map<String, Int> = entries.mapNotNull { entry ->
            val count = entry.substringAfterLast('=', "").toIntOrNull() ?: return@mapNotNull null
            entry.substringBeforeLast('=') to count
        }.toMap()

        fun writeStops(stops: Map<String, Int>): Set<String> = stops.mapTo(hashSetOf()) { (id, count) -> "$id=$count" }

        /** [stops] with every one of the task [id]'s first [runs] runs in it; see [forgiveRuns]. */
        fun forgiven(stops: Map<String, Int>, id: UUID, runs: Int): Map<String, Int> =
            stops + (id.toString() to maxOf(stops[id.toString()] ?: 0, runs))

        /** [ends] ([ENDED]) with the end of the task [id] recorded and those of tasks not [unfinished] dropped. */
        fun recordedEnds(ends: Set<String>, id: UUID, output: Data, unfinished: Set<String>): Set<String> =
            unfinishedEnds(ends, unfinished - id.toString()) + "$id=${Base64Compat.encodeToString(output.toByteArray())}"

        /** The entries of [ends] ([ENDED]) of the [unfinished] tasks. */
        fun unfinishedEnds(ends: Set<String>, unfinished: Set<String>): Set<String> = ends.filterTo(hashSetOf()) { endId(it) in unfinished }

        /** The output [ends] ([ENDED]) holds for the task [id]; null when none, or when it does not parse. */
        fun endIn(ends: Set<String>, id: UUID): Data? = ends.firstOrNull { endId(it) == id.toString() }?.let { entry ->
            runCatching { Data.fromByteArray(Base64Compat.decode(entry.substringAfter('='))) }.getOrNull()
        }

        private fun endId(entry: String): String = entry.substringBefore('=')
    }
}

/**
 * Archives the unfinished [works] read; null when one does not say (queued by an older version).
 */
internal fun archivesInUse(works: List<WorkInfo>): Set<String>? =
    works.filterNot { it.state.isFinished }.mapTo(mutableSetOf()) { work ->
        archiveOf(work) ?: return null
    }.apply { remove("") }

/** The archive file name the import [work] reads; empty when it makes its own, null when it does not say. */
internal fun archiveOf(work: WorkInfo): String? = work.tagValue(DictionaryImports.ARCHIVE_TAG_PREFIX)

internal fun Set<String>.tagValue(prefix: String): String? = firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)

private fun WorkInfo.tagValue(prefix: String): String? = tags.tagValue(prefix)

/**
 * What the task [data] installs, the same for two installs of one catalog entry; null for any other import.
 */
internal fun downloadKey(data: Data): String? {
    if (data.getString(KEY_SOURCE) !in DictionaryImports.DOWNLOAD_SOURCES) return null
    return data.getString(KEY_ENTRY_ID)?.let { "entry:$it" }
}

/**
 * The unfinished task of the install [key], or else its last failed one, which may be resumed; tasks the user
 * [cancelled] or [dismissed] are left out.
 */
internal fun sameDownload(works: List<WorkInfo>, key: String?, cancelled: Set<String>, dismissed: Set<String>): WorkInfo? {
    if (key == null) return null
    val same = works.filter {
        it.tagValue(DictionaryImports.DOWNLOAD_TAG_PREFIX) == key && it.state != WorkInfo.State.CANCELLED &&
            it.id.toString() !in cancelled && it.id.toString() !in dismissed
    }
    return same.firstOrNull { !it.state.isFinished } ?: same.filter { it.outputData.getBoolean(KEY_RESUMABLE, false) }.maxByOrNull { it.order() }
}

/**
 * A bundled install task that is still queued and has not yet read the pending asset list; running tasks are excluded
 * so a newly marked repair still gets a follow-up run.
 */
internal fun queuedBundledWork(works: List<WorkInfo>, cancelled: Set<String>): WorkInfo? =
    works.firstOrNull { work ->
        work.tagValue(DictionaryImports.SOURCE_TAG_PREFIX) == SOURCE_BUNDLED &&
            (work.state == WorkInfo.State.ENQUEUED || work.state == WorkInfo.State.BLOCKED) &&
            work.id.toString() !in cancelled
    }

/** The chain with the fewest unfinished tasks, those the user [cancelled] left out; the first on a tie. */
internal fun leastLoadedChain(works: List<WorkInfo>, cancelled: Set<String>): Int {
    val loads = IntArray(DictionaryImports.QUEUES.size)
    works.filter { !it.state.isFinished && it.id.toString() !in cancelled }.forEach { loads[it.chain()]++ }
    return loads.indices.minBy { loads[it] }
}

private fun WorkInfo.chain(): Int =
    tagValue(DictionaryImports.CHAIN_TAG_PREFIX)?.toIntOrNull()?.takeIf { it in DictionaryImports.QUEUES.indices } ?: 0

/**
 * The import works as tasks, in queue order; those the user cancelled ([cancelled] ids), those a dictionary reset
 * cancelled and the stopped downloads of earlier versions ([isOldDownload]) are left out.
 */
internal fun importTasks(
    infos: List<WorkInfo>,
    cancelled: Set<String> = emptySet(),
    dismissed: Set<String> = emptySet(),
): List<ImportTask> =
    infos.filterNot {
        it.state == WorkInfo.State.CANCELLED ||
            it.id.toString() in cancelled ||
            it.id.toString() in dismissed ||
            it.outputData.getBoolean(KEY_CANCELLED, false) ||
            it.isOldDownload()
    }
        .sortedWith(compareBy<WorkInfo> { it.order() }.thenBy { it.id })
        .map { it.toTask() }

/** Whether the finished work is a download of an earlier version that stopped or was queued again: nothing resumes it. */
private fun WorkInfo.isOldDownload(): Boolean {
    if (outputData.getBoolean(KEY_REQUEUED, false)) return true
    val url = outputData.getString(KEY_URL)
    return outputData.getBoolean(KEY_RESUMABLE, false) && url != null && !url.startsWith(ASSET_URL_PREFIX)
}

private fun WorkInfo.order(): Long =
    tags.firstOrNull { it.startsWith(DictionaryImports.ORDER_TAG_PREFIX) }
        ?.removePrefix(DictionaryImports.ORDER_TAG_PREFIX)?.toLongOrNull() ?: 0L

private fun WorkInfo.toTask(): ImportTask {
    val data = if (state.isFinished) outputData else progress
    val name = progress.getString(KEY_NAME)
        ?: tags.firstOrNull { it.startsWith(DictionaryImports.NAME_TAG_PREFIX) }
            ?.removePrefix(DictionaryImports.NAME_TAG_PREFIX).orEmpty()
    val error = outputData.getString(KEY_ERROR)
    val interrupted = outputData.getBoolean(KEY_INTERRUPTED, false)
    val taskState = when (state) {
        // The worker reports its failures as results with an error.
        WorkInfo.State.SUCCEEDED -> if (error != null || interrupted) ImportTask.State.FAILED else ImportTask.State.SUCCEEDED
        WorkInfo.State.FAILED -> ImportTask.State.FAILED
        WorkInfo.State.RUNNING -> when (progress.getString(KEY_STAGE)) {
            STAGE_CHECK -> ImportTask.State.CHECKING_SPACE
            STAGE_CONVERT -> ImportTask.State.CONVERTING
            // Another task imports.
            STAGE_WAIT -> ImportTask.State.QUEUED
            else -> ImportTask.State.IMPORTING
        }
        else -> ImportTask.State.QUEUED
    }
    return ImportTask(
        id = id,
        name = name,
        state = taskState,
        percent = progress.getInt(KEY_PERCENT, -1).takeIf { !state.isFinished && it >= 0 },
        titles = data.getNullableStringArray(KEY_TITLES)?.filterNotNull().orEmpty(),
        error = error,
        shortage = outputData.getLong(KEY_NEEDED_BYTES, -1).takeIf { it >= 0 }?.let { needed ->
            CollectionSpacePlan.NotEnough(needed, outputData.getLong(KEY_FREE_BYTES, 0))
        },
        interrupted = interrupted,
        paused = outputData.getBoolean(KEY_PAUSED, false),
        source = tags.firstOrNull { it.startsWith(DictionaryImports.SOURCE_TAG_PREFIX) }
            ?.removePrefix(DictionaryImports.SOURCE_TAG_PREFIX)
            ?: progress.getString(KEY_SOURCE),
        language = tags.firstOrNull { it.startsWith(DictionaryImports.LANGUAGE_TAG_PREFIX) }?.removePrefix(DictionaryImports.LANGUAGE_TAG_PREFIX),
        catalogEntry = tags.firstOrNull { it.startsWith(DictionaryImports.ENTRY_TAG_PREFIX) }?.removePrefix(DictionaryImports.ENTRY_TAG_PREFIX),
        resumable = taskState == ImportTask.State.FAILED && outputData.getBoolean(KEY_RESUMABLE, false),
    )
}
