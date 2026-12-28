package com.vpr.screenlate.audio

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.audio.DuplicateOfflineAudioException
import com.vpr.screenlate.core.anki.audio.InvalidOfflineAudioException
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.anki.audio.OfflineAudioImport
import com.vpr.screenlate.core.anki.audio.OfflineAudioLanguageException
import com.vpr.screenlate.core.anki.audio.OfflineAudioSpaceException
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.NotificationProgressThrottle
import java.io.FilterInputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@HiltWorker
class OfflineAudioWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted parameters: WorkerParameters,
    private val collections: OfflineAudioCollections,
    private val work: OfflineAudioWork,
) : CoroutineWorker(context, parameters) {
    private val notificationThrottle = NotificationProgressThrottle(maxProgress = PROGRESS_MAX)
    private val cancelIntent by lazy { WorkManager.getInstance(context).createCancelPendingIntent(id) }
    @Volatile
    private var foregroundStarted = false
    @Volatile
    private var channelCreated = false

    init { work.observeGrants() }

    override suspend fun getForegroundInfo(): ForegroundInfo = withContext(Dispatchers.IO) { foregroundInfo() }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) { work.runWorker(id, ::performWork) }

    private suspend fun performWork(): Result {
        val language = Language.of(inputData.getString(LANGUAGE)) ?: return Result.failure()
        // Without a file it is a download that an earlier version queued, and the app no longer downloads.
        val uri = inputData.getString(URI)?.toUri() ?: return Result.success()
        val (initialCopied, initialTotal) = resolveInitialProgress(uri)
        return try {
            if (initialTotal > 0L) {
                setProgressAsync(workDataOf(COPIED to initialCopied, TOTAL to initialTotal))
            }
            try {
                setForeground(foregroundInfo(initialCopied to initialTotal))
                foregroundStarted = true
                if (initialTotal > 0L) {
                    val initialPermille = ((initialCopied.coerceAtMost(initialTotal) * PROGRESS_MAX) / initialTotal)
                        .toInt().coerceIn(0, PROGRESS_MAX)
                    notificationThrottle.shouldNotify(STAGE_PROGRESS, initialPermille)
                } else {
                    notificationThrottle.shouldNotify(STAGE_INDETERMINATE, -1)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Background starts on Android 12+ may not promote to foreground; keep running as regular work.
            }
            importFile(uri, language)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: OfflineAudioLanguageException) {
            failure(WRONG_LANGUAGE)
        } catch (_: DuplicateOfflineAudioException) {
            failure(DUPLICATE)
        } catch (_: OfflineAudioSpaceException) {
            failure(NO_SPACE)
        } catch (_: InvalidOfflineAudioException) {
            failure(INVALID)
        } catch (e: IOException) {
            val storageFull = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<ErrnoException>()
                .any { it.errno == OsConstants.ENOSPC || it.errno == OsConstants.EDQUOT }
            failure(
                when {
                    storageFull -> NO_SPACE
                    e is FileNotFoundException -> FILE_MISSING
                    else -> INVALID
                },
            )
        } catch (_: SecurityException) {
            failure(FILE_MISSING)
        } catch (_: Exception) {
            failure(INVALID)
        }
    }

    private suspend fun importFile(uri: android.net.Uri, language: Language) {
        val resolver = context.contentResolver
        val data = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }
                    ?.let(cursor::getLong)?.takeIf { it > 0 }
                name to size
            }
        val name = data?.first?.takeIf(String::isNotBlank)?.take(120) ?: context.getString(R.string.audio_pack_title)
        val size = data?.second
        val replaces = inputData.getString(REPLACES)
        var computedSha256: String? = null
        var measuredSize: Long? = size
        // Fast pre-check avoids wasting minutes decompressing an already-imported multi-GB archive.
        if (size != null && collections.hasMatchingSourceSize(language, size, excludeId = replaces)) {
            val preHash = resolver.openInputStream(uri)?.use { stream ->
                sha256Stream(stream)
            } ?: throw FileNotFoundException()
            if (collections.hasDuplicateSource(language, preHash, excludeId = replaces)) {
                throw DuplicateOfflineAudioException()
            }
            computedSha256 = preHash
        }
        var builtLocally = false
        collections.install(
            name = name,
            language = language,
            replaces = replaces,
            operationId = id,
            sourceSize = { measuredSize },
            sourceSha256 = { computedSha256 },
            runQuickCheck = { !builtLocally },
        ) { target ->
            resolver.openInputStream(uri)?.use { raw ->
                val progress = Progress()
                val job = currentCoroutineContext()
                if (computedSha256 != null) {
                    val counting = CountingNonClosingInputStream(raw)
                    builtLocally = OfflineAudioImport.write(counting, size, language, target, progress::report)
                    if (measuredSize == null && counting.totalBytes > 0L) measuredSize = counting.totalBytes
                } else {
                    val digest = MessageDigest.getInstance("SHA-256")
                    val hashing = DigestInputStream(raw, digest)
                    // Non-closing wrapper keeps raw/hashing open after XZInputStream.use closes itself.
                    val counting = CountingNonClosingInputStream(hashing)
                    builtLocally = OfflineAudioImport.write(counting, size, language, target, progress::report)
                    // Drain any trailing bytes so the digest and byte count reflect the exact full input file.
                    val tail = ByteArray(8192)
                    while (true) {
                        job.ensureActive()
                        val read = counting.read(tail)
                        if (read < 0) break
                    }
                    computedSha256 = digest.digest().toHexString()
                    if (counting.totalBytes > 0L) measuredSize = counting.totalBytes
                }
                progress.validating()
            } ?: throw FileNotFoundException()
        }
    }

    private inner class Progress(
        private var copied: Long = 0L,
        private var total: Long = 0L,
    ) {
        private var last = -PROGRESS_TICK

        fun report(bytes: Long, length: Long?) {
            copied = bytes
            total = length ?: 0L
            if (copied < last || copied - last >= PROGRESS_TICK) {
                last = copied
                setProgressAsync(workDataOf(COPIED to copied, TOTAL to total))
            }
            updateNotificationProgress(copied, total, validating = false)
        }

        suspend fun validating() {
            setProgress(workDataOf(COPIED to copied, TOTAL to total, VALIDATING to true))
            updateNotificationProgress(copied, total, validating = true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateNotificationProgress(copied: Long, total: Long, validating: Boolean) {
        if (!foregroundStarted) return
        val determinate = total > 0L && !validating
        val clampedCopied = if (determinate) copied.coerceAtMost(total) else copied
        val permille = if (determinate) ((clampedCopied * PROGRESS_MAX) / total).toInt().coerceIn(0, PROGRESS_MAX) else -1
        val stage = when {
            validating -> STAGE_VALIDATING
            determinate -> STAGE_PROGRESS
            else -> STAGE_INDETERMINATE
        }
        if (!notificationThrottle.shouldNotify(stage, permille)) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        runCatching {
            manager.notify(NOTIFICATION, buildNotification(clampedCopied, total, validating, permille))
        }
    }

    private fun failure(code: String): Result = Result.failure(workDataOf(ERROR to code))

    private fun resolveInitialProgress(uri: android.net.Uri?): Pair<Long, Long> {
        if (uri == null) return 0L to 0L
        val fromInput = inputData.getLong(TOTAL, 0L)
        if (fromInput > 0L) return 0L to fromInput
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use 0L
                val col = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (col >= 0 && !cursor.isNull(col)) cursor.getLong(col).coerceAtLeast(0L) else 0L
            }
        }.getOrNull() ?: 0L
        return 0L to queried
    }

    private fun foregroundInfo(
        initial: Pair<Long, Long> = resolveInitialProgress(inputData.getString(URI)?.toUri()),
    ): ForegroundInfo {
        val total = initial.second.coerceAtLeast(0L)
        val copied = if (total > 0L) initial.first.coerceIn(0L, total) else 0L
        val permille = if (total > 0L) ((copied * PROGRESS_MAX) / total).toInt().coerceIn(0, PROGRESS_MAX) else -1
        val notification = buildNotification(copied = copied, total = total, validating = false, permille = permille)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION, notification)
        }
    }

    private fun buildNotification(copied: Long, total: Long, validating: Boolean, permille: Int): Notification {
        if (!channelCreated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.audio_pack_title), NotificationManager.IMPORTANCE_LOW),
            )
            channelCreated = true
        }
        val titleRes = if (validating) R.string.audio_pack_validating else R.string.audio_pack_importing
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(titleRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel),
                cancelIntent,
            )
        if (permille in 0..PROGRESS_MAX && total > 0L && !validating) {
            builder
                .setProgress(PROGRESS_MAX, permille, false)
                .setSubText("${permille / 10}%")
                .setContentText(
                    context.getString(
                        R.string.audio_pack_progress,
                        Formatter.formatFileSize(context, copied),
                        Formatter.formatFileSize(context, total),
                    ),
                )
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        const val WORK = "offline-audio-import"
        const val URI = "uri"
        const val LANGUAGE = "language"
        const val REPLACES = "replaces"
        const val COPIED = "copied"
        const val TOTAL = "total"
        const val VALIDATING = "validating"
        const val ERROR = "error"
        const val WRONG_LANGUAGE = "language"
        const val DUPLICATE = "duplicate"
        const val NO_SPACE = "space"
        const val FILE_MISSING = "file"
        const val INVALID = "invalid"
        private const val LANGUAGE_TAG_PREFIX = "offline-audio-lang:"
        private const val CHANNEL = "offline-audio"
        private const val NOTIFICATION = 33713
        private const val STAGE_INDETERMINATE = 0
        private const val STAGE_PROGRESS = 1
        private const val STAGE_VALIDATING = 2
        private const val PROGRESS_MAX = 1_000
        private const val PROGRESS_TICK = 512L * 1024

        fun languageTag(language: Language): String = "$LANGUAGE_TAG_PREFIX${language.code}"
    }
}

internal fun releaseAudioImportPermission(resolver: ContentResolver, uri: String) {
    runCatching { resolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}

/** Counts bytes read while suppressing downstream `close()` so outer hashing/draining can finish safely. */
internal class CountingNonClosingInputStream(input: InputStream) : FilterInputStream(input) {
    var totalBytes: Long = 0L
        private set

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) totalBytes++
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = super.read(b, off, len)
        if (count > 0) totalBytes += count
        return count
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        val scratch = ByteArray(minOf(n, 8192L).toInt())
        var skipped = 0L
        while (skipped < n) {
            val toRead = minOf(scratch.size.toLong(), n - skipped).toInt()
            val count = read(scratch, 0, toRead)
            if (count < 0) break
            skipped += count
        }
        return skipped
    }

    override fun close() = Unit
}

internal suspend fun sha256Stream(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    val job = currentCoroutineContext()
    while (true) {
        job.ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    return digest.digest().toHexString()
}

private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
