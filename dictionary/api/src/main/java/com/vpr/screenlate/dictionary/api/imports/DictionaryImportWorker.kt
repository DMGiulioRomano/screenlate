package com.vpr.screenlate.dictionary.api.imports

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.dictionary.api.languages.InstalledLanguages
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.NotificationProgressThrottle
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.dictionary.api.DictionaryImportException
import com.vpr.screenlate.dictionary.api.R
import com.vpr.screenlate.dictionary.api.catalog.ASSET_URL_PREFIX
import com.vpr.screenlate.dictionary.api.catalog.BUILD_CORPUS_COUNTS
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Imports dictionaries in the background: the archives bundled in the APK or a local archive file; builds the
 * dictionaries the catalog has as source files ([CatalogEntry.build]); also installs the on-device recognition models
 * the app carries. Runs as a foreground `dataSync` job so the system does not stop a long import.
 */
@HiltWorker
class DictionaryImportWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: DictionaryRepository,
    private val storage: DictionaryStorage,
    private val bundled: BundledDictionaries,
    private val catalog: DictionaryCatalog,
    private val installedLanguages: InstalledLanguages,
    private val imports: DictionaryImports,
    private val profiles: LanguageProfiles,
    private val models: ModelInstaller,
    private val titleSettings: DictionaryTitleSettings,
) : CoroutineWorker(context, params) {
    /** Languages for dictionaries whose index.json names none. */
    private val catalogEntries: List<CatalogEntry> by lazy { catalog.local() }

    /** The entry of the carried file the bundled install is at; that task has no name of its own. */
    @Volatile
    private var carriedEntry: CatalogEntry? = null

    /** The notification shows no Cancel ([importArchive]). */
    private var cancelHidden = false
    @Volatile
    private var foregroundStarted = false
    @Volatile
    private var channelCreated = false
    @Volatile
    private var lastNotificationPercent = -1
    private val cancelIntent by lazy { ImportCancelReceiver.intent(applicationContext, id) }
    private val notificationThrottle = NotificationProgressThrottle()

    /**
     * Whether this run is counted as one the app did not die in ([DictionaryImports.markStopped]): set while it
     * waits for another task's import, so that a death then does not count towards [MAX_RUN_ATTEMPTS].
     */
    private var uncounted = false

    override suspend fun doWork(): Result = imports.tracked {
        val source = inputData.getString(KEY_SOURCE)
        Log.i(TAG, "Task $id ($source) started, run ${runAttemptCount + 1}")
        try {
            withContext(Dispatchers.IO) {
                val ended = imports.endOf(id)
                // WorkManager counts every run, also those the system stopped; only deaths of the app count here.
                val interrupted = interruptions(runAttemptCount, imports.stopsOf(id))
                val result = when {
                    // WorkManager stopped the last run just as it ended and dropped its result; the task stays as it ended.
                    ended != null -> {
                        Log.i(TAG, "Task $id ended in its last run; not run again")
                        Result.success(ended)
                    }
                    imports.isCancelled(id) -> cancelled(started = false)
                    // Started over once after the app died during it; a second death may well be the import's own
                    // doing, e.g. a damaged archive, and another try would only repeat it.
                    interrupted >= MAX_RUN_ATTEMPTS -> {
                        Log.w(TAG, "Task $id interrupted $interrupted times; not started again")
                        removeLeftovers()
                        discardInput()
                        // App starts queue the bundled install again; the same archives would end the same way. A
                        // failed work would fail the imports queued after it, so a failed write is only logged.
                        if (source == SOURCE_BUNDLED) {
                            try {
                                bundled.pauseUntilUpdate()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "Pausing the bundled install failed", e)
                            }
                        }
                        Result.success(resumable(workDataOf(KEY_INTERRUPTED to true, KEY_PAUSED to (source == SOURCE_BUNDLED))))
                    }
                    else -> {
                        removeLeftovers()
                        imports.cancellable(id) { work() } ?: cancelled(started = true)
                    }
                }
                ended(result.outputData)
                result
            }
        } catch (e: CancellationException) {
            if (!isStopped) throw e
            // Cancelled by a dictionary reset, or stopped by the system, which runs it again later.
            val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopReason else WorkInfo.STOP_REASON_UNKNOWN
            Log.i(TAG, "Task $id stopped by WorkManager (reason $reason): ${afterStop(reason)}")
            withContext(NonCancellable) {
                try {
                    if (!uncounted) imports.markStopped(id)
                } catch (e: Exception) {
                    Log.w(TAG, "Recording the stop failed: ${e.javaClass.simpleName}")
                }
            }
            throw e
        }
    }

    private fun cancelled(started: Boolean): Result {
        Log.i(TAG, if (started) "Task $id cancelled while running" else "Task $id cancelled before it started")
        // A task cancelled before it ran never got to the clean-up at the end of its run.
        discardInput()
        return Result.success(workDataOf(KEY_CANCELLED to true))
    }

    /**
     * Records the task's end ([DictionaryImports.recordEnd]) before anything else of the run, then forgets its cancel
     * and stops: a stop by WorkManager from here on drops the [output], and the run it starts then ends with it.
     */
    private suspend fun ended(output: Data) {
        withContext(NonCancellable) {
            try {
                imports.recordEnd(id, output)
            } catch (e: Exception) {
                Log.w(TAG, "Recording the end of task $id failed: ${e.javaClass.simpleName}")
            }
        }
        imports.forgetCancel(id)
        imports.forgetStops(id)
    }

    /**
     * The first import of a process removes what imports cut short by an earlier process left behind, before it
     * needs the space itself; an import started again after the process died writes new files. One cancelled before
     * it got to that leaves it to the next.
     */
    private suspend fun removeLeftovers() {
        if (imports.leftoversRemoved) return
        try {
            repository.cleanUp(imports.archivesInUse())
            imports.forgetEnded()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Removing import leftovers failed", e)
        }
        imports.leftoversRemoved = true
    }

    private suspend fun work(): Result {
        val name = inputData.getString(KEY_NAME).orEmpty()
        try {
            setForeground(foregroundInfo(shownName()))
            foregroundStarted = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Task $id runs without a foreground service: ${e.javaClass.simpleName}")
        }
        val started = System.currentTimeMillis()
        // Failures are results with an error: a failed work would fail every import queued after it unrun.
        val output = try {
            val titles = when (inputData.getString(KEY_SOURCE)) {
                SOURCE_BUNDLED -> oneImportAtATime(name) { installBundled() }
                SOURCE_FILE -> oneImportAtATime(name) { listOf(importFile(File(requireNotNull(inputData.getString(KEY_PATH))))) }
                SOURCE_YOMITAN_BACKUP -> oneImportAtATime(name) { importCollection(name) }
                SOURCE_URL -> {
                    val carried = bundled.dictionaryAt(inputData.getString(KEY_URL)) ?: return oldDownload()
                    oneImportAtATime(name) {
                        setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT))
                        listOf(installCarried(carried, name))
                    }
                }
                SOURCE_MODEL -> {
                    val id = inputData.getString(KEY_ENTRY_ID)
                    val entry = catalogEntries.firstOrNull { it.id == id && it.isModel && it.isBundled } ?: return oldDownload()
                    listOf(
                        installAsset(entry.downloadUrl.removePrefix(ASSET_URL_PREFIX), name) { archive ->
                            models.install(entry, archive)
                            entry.title
                        },
                    )
                }
                else -> error("Unknown import source")
            }
            Log.i(TAG, "Task $id done in ${System.currentTimeMillis() - started} ms, installed: $titles")
            workDataOf(KEY_TITLES to titles.toTypedArray())
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotEnoughSpaceException) {
            Log.w(TAG, "Task $id: not enough space: ${e.neededBytes shr 20} MB needed, ${e.freeBytes shr 20} MB free")
            workDataOf(KEY_ERROR to e.message, KEY_NEEDED_BYTES to e.neededBytes, KEY_FREE_BYTES to e.freeBytes)
        } catch (e: Exception) {
            Log.w(TAG, "Task $id failed after ${System.currentTimeMillis() - started} ms", e.redacted())
            // Work data is limited to 10 KB.
            resumable(workDataOf(KEY_ERROR to (e.message ?: e.javaClass.simpleName).take(MAX_ERROR_LENGTH)))
        }
        return Result.success(output)
    }

    /** Ends a download that an earlier version queued, as one the user cancelled: the app no longer downloads anything. */
    private fun oldDownload(): Result {
        Log.i(TAG, "Task $id is a download of an earlier version; dropped")
        return Result.success(workDataOf(KEY_CANCELLED to true))
    }

    /** [output] of a failed install of a carried file with what [DictionaryImports.resume] needs; other imports' output as it is. */
    private fun resumable(output: Data): Data {
        val source = inputData.getString(KEY_SOURCE)
        if (source != SOURCE_URL && source != SOURCE_MODEL) return output
        return Data.Builder()
            .putAll(inputData.keyValueMap.filterKeys { it in DictionaryImports.RESUME_KEYS })
            .putAll(output)
            .putBoolean(KEY_RESUMABLE, true)
            .build()
    }

    /** Counts this run as one the app did not die in; once per run. */
    private suspend fun countRunAsStopped() {
        if (uncounted) return
        imports.markStopped(id)
        uncounted = true
    }

    /** Takes back [countRunAsStopped]: what follows counts again. */
    private suspend fun countRunAgain() {
        if (!uncounted) return
        imports.unmarkStopped(id)
        uncounted = false
    }

    /**
     * Runs the import step [block] once no other task imports ([DictionaryImports.importing]). While it waits, the
     * task shows as waiting, and a death of the app, likely caused by the other import, does not count against it.
     */
    private suspend fun <T> oneImportAtATime(name: String, block: suspend () -> T): T = imports.importing(
        onWait = {
            Log.i(TAG, "Task $id waits for another import")
            countRunAsStopped()
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_WAIT))
        },
    ) {
        countRunAgain()
        block()
    }

    private suspend fun installBundled(): List<String> {
        if (bundled.isPaused()) {
            Log.w(TAG, "Bundled install skipped: paused until the app is updated")
            return emptyList()
        }
        // Their language may be off, or not chosen yet on a first run; turning it on installs them.
        val wanted = !profiles.firstRunPending.first() && bundled.language in profiles.current().turnedOn
        if (!wanted) Log.i(TAG, "Bundled install skipped: their language is off")
        val carriedModels = if (wanted) bundled.pendingModels() else emptyList()
        val pending = if (wanted) bundled.pending { repository.getAll().map { BundledDictionaries.Copy(it.title, it.revision) } } else emptyList()
        // The models come first: they take seconds, and nothing can be read off the screen without them.
        return installEach(carriedModels + pending, ::nameOf) { asset, percent ->
            val name = nameOf(asset)
            Log.i(TAG, "Installing ${asset.name} (${asset.size shr 10} KB)")
            carriedEntry = catalog.shipped[bundled.entryOf(asset)]
            if (cancelHidden) updateNotification(cancellable = true)
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT, KEY_SOURCE to SOURCE_BUNDLED, KEY_PERCENT to percent))
            updateNotificationProgress(NOTIFY_STAGE_IMPORT_COLLECTION, percent)
            val started = System.currentTimeMillis()
            val title = if (asset in carriedModels) installCarriedModel(asset) else installCarried(asset, name, percent)
            // Done for good: a run cut short continues with the next one, however often it was cut short before.
            imports.forgiveRuns(id, runAttemptCount)
            Log.i(TAG, "Installed ${asset.name} in ${System.currentTimeMillis() - started} ms")
            title
        }.also {
            repository.fillBundledTagNotes(bundled::tagNotesOf)
            repository.decodeStoredTexts()
            repository.replaceIndexAll(catalogEntries)
            try {
                installedLanguages.fillOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Filling in languages failed", e)
            }
        }
    }

    /** What a file the app carries is called while it installs: the title of its catalog entry. */
    private fun nameOf(asset: BundledDictionaries.Asset): String = catalog.shipped[bundled.entryOf(asset)]?.title ?: asset.displayName

    /**
     * Installs the dictionary the app carries as [asset], in place of the one this task updates or of a copy with its
     * title, and records it as installed from the app.
     */
    private suspend fun installCarried(asset: BundledDictionaries.Asset, name: String, percent: Int = -1): String {
        val entry = catalog.shipped[bundled.entryOf(asset)]
        requireSpace(asset, entry)
        val archive = storage.newArchiveFile()
        try {
            bundled.copy(asset, archive)
            val dictionary = if (entry?.build != null) {
                buildAndImport(entry, archive, name, isBundled = true, percent = percent)
            } else {
                importArchive(archive, isBundled = true, replaces = inputData.getLong(KEY_REPLACE_ID, -1).takeIf { it >= 0 })
            }
            bundled.markInstalled(asset, dictionary.title, dictionary.revision)
            return dictionary.title
        } finally {
            archive.delete()
        }
    }

    /** Installs the recognition model the app carries as [asset], unless the user has it already in any version. */
    private suspend fun installCarriedModel(asset: BundledDictionaries.Asset): String {
        val entry = requireNotNull(catalog.shipped[bundled.entryOf(asset)]) { "${asset.name} is not in the catalog" }
        if (!models.has(entry)) {
            requireSpace(asset, entry)
            val archive = storage.newArchiveFile()
            try {
                bundled.copy(asset, archive)
                models.install(entry, archive)
            } finally {
                archive.delete()
            }
        }
        bundled.markModelSettled(asset)
        return entry.title
    }

    /** Fails before writing anything when the copy of [asset] and what it becomes do not fit the storage. */
    @SuppressLint("UsableSpace")
    private fun requireSpace(asset: BundledDictionaries.Asset, entry: CatalogEntry?) {
        val needed = asset.size + (entry?.installedBytesAtMost ?: asset.size)
        val free = storage.root.apply { mkdirs() }.usableSpace
        if (free < needed) throw NotEnoughSpaceException(needed, free)
    }

    private suspend fun importFile(archive: File): String {
        Log.i(TAG, "Importing a file of ${archive.length() shr 10} KB")
        setProgress(workDataOf(KEY_STAGE to STAGE_IMPORT))
        try {
            return importArchive(archive).title
        } finally {
            discardInput()
        }
    }

    /**
     * Deletes the copy of the picked file this import reads and gives back the access to the file it kept.
     */
    private fun discardInput() {
        val path = inputData.getString(KEY_PATH)
        when (inputData.getString(KEY_SOURCE)) {
            SOURCE_FILE -> if (inputData.getBoolean(KEY_DELETE_FILE, false)) path?.let { File(it).delete() }
            SOURCE_YOMITAN_BACKUP -> {
                path?.let { File(it).delete() }
                inputData.getString(KEY_URI)?.let { uri ->
                    runCatching {
                        applicationContext.contentResolver
                            .releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
        }
    }

    /**
     * Splits a Yomitan collection export into archives of the chosen dictionaries and imports them one by one.
     * The export is read from the picked document when the app kept access to it, otherwise from a copy.
     *
     * A first pass measures the chosen dictionaries: the archives are written uncompressed when there is room
     * for that, compressed when only that fits, and nothing is written when even that does not fit. With plenty of
     * room ([CollectionSpace.clearlyEnough]) the pass is skipped and the archives are uncompressed. Free space leaves
     * out the cache the system could clear: counting it would need `StorageManager.allocateBytes` before writing.
     */
    @SuppressLint("UsableSpace")
    private suspend fun importCollection(name: String): List<String> {
        val uri = inputData.getString(KEY_URI)?.toUri()
        val copy = inputData.getString(KEY_PATH)?.let(::File)
        val selected = inputData.getNullableStringArray(KEY_SELECTED)?.filterNotNull()?.toSet()
        val size = inputData.getLong(KEY_SIZE, -1)
        val staging = storage.newStagingDirectory()
        val job = currentCoroutineContext().job
        fun open() = uri?.let { applicationContext.contentResolver.openInputStream(it) }
            ?: copy?.inputStream()
            ?: throw IOException("Cannot open the file")
        fun progress(stage: String): (Long) -> Unit {
            val throttle = ProgressThrottle()
            return { read ->
                // Called every few megabytes from blocking reads, which otherwise run to the end of a cancelled import.
                job.ensureActive()
                if (size > 0) {
                    val percent = (read * 100 / size).toInt().coerceIn(0, 100)
                    if (throttle.pass(percent)) {
                        setProgressAsync(workDataOf(KEY_NAME to name, KEY_STAGE to stage, KEY_PERCENT to percent))
                        updateNotificationProgress(stageNotificationId(stage), percent)
                    }
                }
            }
        }
        try {
            var started = System.currentTimeMillis()
            val free = staging.usableSpace
            Log.i(
                TAG,
                "Collection of ${size shr 20} MB, read ${if (uri != null) "in place" else "from a copy"}, " +
                    "${selected?.size ?: "all"} dictionaries chosen",
            )
            val plan = if (CollectionSpace.clearlyEnough(size, free)) {
                Log.i(TAG, "Skipped measuring: ${free shr 20} MB free for a ${size shr 20} MB file")
                CollectionSpacePlan.Uncompressed
            } else {
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_CHECK, KEY_PERCENT to 0))
                updateNotificationProgress(NOTIFY_STAGE_CHECK, 0)
                val sizes = open().use { YomitanBackup.measure(it, selected, progress(STAGE_CHECK)) }
                CollectionSpace.plan(sizes, free).also { plan ->
                    Log.i(
                        TAG,
                        "Measured ${sizes.size} dictionaries in ${System.currentTimeMillis() - started} ms: $plan; " +
                            "peak ${CollectionSpace.peakBytes(sizes, compressed = false) shr 20} MB uncompressed, " +
                            "${CollectionSpace.peakBytes(sizes, compressed = true) shr 20} MB compressed, " +
                            "${free shr 20} MB free",
                    )
                }
            }
            if (plan is CollectionSpacePlan.NotEnough) throw NotEnoughSpaceException(plan.neededBytes, plan.freeBytes)
            started = System.currentTimeMillis()
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_CONVERT, KEY_PERCENT to 0))
            updateNotificationProgress(NOTIFY_STAGE_CONVERT, 0)
            val compress = plan == CollectionSpacePlan.Compressed
            val backup = YomitanBackup(staging, compress)
            val archives = open().use { backup.convert(it, selected, progress(STAGE_CONVERT)) }
            Log.i(TAG, "Wrote ${archives.size} archives in ${System.currentTimeMillis() - started} ms")
            started = System.currentTimeMillis()
            val titles = importEach(archives, backup::titleOf) { index, archive ->
                if (cancelHidden) updateNotification(cancellable = true)
                val percent = index * 100 / archives.size
                updateNotificationProgress(NOTIFY_STAGE_IMPORT_COLLECTION, percent)
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT, KEY_PERCENT to percent))
                importArchive(archive).title
            }
            Log.i(TAG, "Imported ${titles.size} dictionaries in ${System.currentTimeMillis() - started} ms")
            return titles
        } finally {
            staging.deleteRecursively()
            discardInput()
        }
    }

    /** Copies the archive the app carries at [path] in its assets into a new archive file, which [install] gets. */
    private suspend fun installAsset(path: String, name: String, install: suspend (File) -> String): String {
        val archive = storage.newArchiveFile()
        try {
            withContext(Dispatchers.IO) {
                applicationContext.assets.open(path).use { input -> archive.outputStream().use { input.copyTo(it) } }
            }
            Log.i(TAG, "Copied the bundled archive $path, ${archive.length() shr 10} KB")
            return oneImportAtATime(name) {
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT))
                updateNotificationProgress(NOTIFY_STAGE_INDETERMINATE, -1)
                install(archive)
            }
        } finally {
            archive.delete()
        }
    }

    /**
     * Builds the dictionary of [entry] from its checked [source] file and imports it. A frequency dictionary built
     * for a language sorts its results, unless the user chose another one.
     */
    private suspend fun buildAndImport(
        entry: CatalogEntry,
        source: File,
        name: String,
        isBundled: Boolean = false,
        percent: Int = -1,
    ): DictionaryEntity {
        requireChecksum(source, requireNotNull(entry.sha256))
        setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_CONVERT, KEY_PERCENT to percent))
        val archive = storage.newArchiveFile()
        try {
            val started = System.currentTimeMillis()
            val version = requireNotNull(entry.version)
            val words = when (entry.build) {
                BUILD_CORPUS_COUNTS -> CorpusCountsDictionary.build(source, entry.sourceLanguage, version, archive)
                else -> WordfreqDictionary.build(source, entry.sourceLanguage, version, archive)
            }
            Log.i(TAG, "Built ${entry.id}: $words words, ${archive.length() shr 10} KB in ${System.currentTimeMillis() - started} ms")
            currentCoroutineContext().ensureActive()
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT, KEY_PERCENT to percent))
            val replaces = inputData.getLong(KEY_REPLACE_ID, -1).takeIf { it >= 0 }
            val dictionary = importArchive(archive, isBundled, replaces)
            if (dictionary.kind == DictionaryKind.FREQUENCY) {
                Language.withDictionaries(entry.sourceLanguage).forEach { repository.preferSortDictionary(it, dictionary.id) }
            }
            return dictionary
        } finally {
            archive.delete()
        }
    }

    /**
     * [DictionaryRepository.import] whose notification has no Cancel while the dictionary is registered: a cancel then
     * comes too late, and the dictionary would be installed anyway. The task's next import shows Cancel again. A dictionary
     * that got another title takes its settings along ([DictionaryTitleSettings]).
     */
    private suspend fun importArchive(
        archive: File,
        isBundled: Boolean = false,
        replaces: Long? = null,
    ): DictionaryEntity {
        if (cancelHidden) updateNotification(cancellable = true)
        val titles = repository.getAll().associate { it.id to it.title }
        val dictionary = repository.import(archive, isBundled, replaces, catalogEntries, onRegister = { updateNotification(cancellable = false) })
        // The dictionary is in place: its settings follow it, also when the task is cancelled now.
        titles[dictionary.id]?.takeIf { it != dictionary.title }?.let { old ->
            withContext(NonCancellable) { titleSettings.renamed(old, dictionary.title) }
        }
        return dictionary
    }

    private suspend fun updateNotification(cancellable: Boolean) {
        cancelHidden = !cancellable
        try {
            setForeground(foregroundInfo(shownName(), cancellable, lastNotificationPercent))
            foregroundStarted = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Task $id: updating its notification failed: ${e.javaClass.simpleName}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateNotificationProgress(stage: Int, percent: Int) {
        lastNotificationPercent = if (percent in 0..100) percent else -1
        if (!foregroundStarted) return
        if (!notificationThrottle.shouldNotify(stage, percent)) return
        val manager = NotificationManagerCompat.from(applicationContext)
        if (!manager.areNotificationsEnabled()) return
        val chain = tags.tagValue(DictionaryImports.CHAIN_TAG_PREFIX)?.toIntOrNull() ?: 0
        runCatching {
            manager.notify(NOTIFICATION_ID + chain, buildNotification(shownName(), !cancelHidden, lastNotificationPercent))
        }
    }

    private fun stageNotificationId(stage: String): Int = when (stage) {
        STAGE_CHECK -> NOTIFY_STAGE_CHECK
        STAGE_CONVERT -> NOTIFY_STAGE_CONVERT
        STAGE_IMPORT -> NOTIFY_STAGE_IMPORT_COLLECTION
        else -> NOTIFY_STAGE_INDETERMINATE
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(shownName())

    private fun shownName(): String = carriedEntry?.displayTitle()
        ?: shownImportName(inputData.getString(KEY_NAME).orEmpty(), inputData.getString(KEY_ENTRY_ID), catalogEntries)

    private fun foregroundInfo(name: String, cancellable: Boolean = true, percent: Int = -1): ForegroundInfo {
        val notification = buildNotification(name, cancellable, percent)
        // One notification per chain: two tasks run at a time.
        val chain = tags.tagValue(DictionaryImports.CHAIN_TAG_PREFIX)?.toIntOrNull() ?: 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID + chain, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID + chain, notification)
        }
    }

    private fun buildNotification(name: String, cancellable: Boolean, percent: Int): android.app.Notification {
        if (!channelCreated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.dictionary_import_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            channelCreated = true
        }
        val builder = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dictionary_import)
            .setContentTitle(applicationContext.getString(R.string.dictionary_import_notification))
            .setContentText(name)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .apply {
                if (cancellable) addAction(0, applicationContext.getString(R.string.dictionary_import_cancel), cancelIntent)
            }
        if (percent in 0..100) {
            builder.setProgress(100, percent, false).setSubText("$percent%")
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        const val KEY_SOURCE = "source"
        const val KEY_NAME = "name"
        const val KEY_PATH = "path"
        const val KEY_URL = "url"
        const val KEY_REPLACE_ID = "replace_id"
        const val KEY_DELETE_FILE = "delete_file"
        const val KEY_TITLES = "titles"

        /** The catalog entry a task installs. */
        const val KEY_ENTRY_ID = "entry_id"
        const val KEY_ERROR = "error"

        /** Output of an import the app died during twice; see [MAX_RUN_ATTEMPTS]. */
        const val KEY_INTERRUPTED = "interrupted"

        /** Output of an interrupted bundled install: none runs until [BundledDictionaries.resumeInstall]. */
        const val KEY_PAUSED = "paused"

        /** Output of an import the user cancelled. */
        const val KEY_CANCELLED = "cancelled"

        /** Output of a failed install of a carried file: it holds the input [DictionaryImports.resume] queues again. */
        const val KEY_RESUMABLE = "resumable"

        /** Output of a download of an earlier version that was queued again as another task. */
        const val KEY_REQUEUED = "requeued"
        const val KEY_STAGE = "stage"
        const val KEY_PERCENT = "percent"
        const val KEY_URI = "uri"
        const val KEY_SELECTED = "selected"
        const val KEY_SIZE = "size"
        const val KEY_NEEDED_BYTES = "needed_bytes"
        const val KEY_FREE_BYTES = "free_bytes"

        const val SOURCE_BUNDLED = "bundled"
        const val SOURCE_FILE = "file"
        const val SOURCE_URL = "url"
        const val SOURCE_YOMITAN_BACKUP = "yomitan_backup"
        const val SOURCE_MODEL = "model"

        const val STAGE_IMPORT = "import"
        const val STAGE_CONVERT = "convert"
        const val STAGE_CHECK = "check"

        /** A task waiting for another task's import; see [DictionaryImports.importing]. */
        const val STAGE_WAIT = "wait"

        private const val TAG = "DictionaryImport"
        private const val CHANNEL_ID = "dictionary_imports"
        private const val NOTIFICATION_ID = 1001
        private const val NOTIFY_STAGE_INDETERMINATE = 0
        private const val NOTIFY_STAGE_CHECK = 2
        private const val NOTIFY_STAGE_CONVERT = 3
        private const val NOTIFY_STAGE_IMPORT_COLLECTION = 4
        private const val MAX_ERROR_LENGTH = 2000

        /** Runs of one import: the first, and one more after the app died during it (owner). */
        private const val MAX_RUN_ATTEMPTS = 2

        /** What follows a stop by WorkManager for [reason] (`WorkInfo.STOP_REASON_*`), for the log. */
        fun afterStop(reason: Int): String = when (reason) {
            WorkInfo.STOP_REASON_CANCELLED_BY_APP -> "cancelled"
            else -> "runs again later"
        }

        /**
         * Earlier runs of a task the app died in: WorkManager's [runAttemptCount] less the runs the system [stops]
         * ([DictionaryImports.markStopped]), which WorkManager counts as well.
         */
        fun interruptions(runAttemptCount: Int, stops: Int): Int = (runAttemptCount - stops).coerceAtLeast(0)
    }
}

/**
 * Imports [archives] in order and deletes each one afterwards. A dictionary that fails does not keep the others out:
 * the failures are thrown together at the end, each named by [titleOf].
 */
internal suspend fun importEach(
    archives: List<File>,
    titleOf: (File) -> String?,
    import: suspend (index: Int, archive: File) -> String,
): List<String> {
    val failures = mutableListOf<String>()
    val titles = archives.mapIndexedNotNull { index, archive ->
        try {
            import(index, archive)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DictionaryImport", "A dictionary of the collection failed", e)
            failures += "${titleOf(archive) ?: archive.name}: ${e.message ?: e.javaClass.simpleName}"
            null
        } finally {
            archive.delete()
        }
    }
    if (failures.isNotEmpty()) throw DictionaryImportException(failures.joinToString("; "))
    return titles
}

/**
 * Installs the files the app carries in order; [install] gets each with the percent of all their bytes that is done
 * before it. One that fails does not keep the others out, as in [importEach], but a full storage ends the install.
 */
internal suspend fun installEach(
    assets: List<BundledDictionaries.Asset>,
    nameOf: (BundledDictionaries.Asset) -> String,
    install: suspend (asset: BundledDictionaries.Asset, percent: Int) -> String,
): List<String> {
    val total = assets.sumOf { it.size }.coerceAtLeast(1)
    var done = 0L
    val failures = mutableListOf<String>()
    val titles = assets.mapNotNull { asset ->
        try {
            install(asset, (done * 100 / total).toInt())
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotEnoughSpaceException) {
            throw e
        } catch (e: Exception) {
            Log.w("DictionaryImport", "Installing ${asset.name} failed", e)
            failures += "${nameOf(asset)}: ${e.message ?: e.javaClass.simpleName}"
            null
        } finally {
            done += asset.size
        }
    }
    if (failures.isNotEmpty()) throw DictionaryImportException(failures.joinToString("; "))
    return titles
}

/** Throws [IOException] when [file] does not match [sha256]. */
internal fun requireChecksum(file: File, sha256: String) {
    if (!WordfreqDictionary.hasChecksum(file, sha256)) throw IOException("The file does not match its checksum")
}
