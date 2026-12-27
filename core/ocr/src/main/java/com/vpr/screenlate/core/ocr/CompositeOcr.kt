package com.vpr.screenlate.core.ocr

import android.graphics.Bitmap
import android.os.SystemClock
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.ocr.model.DeviceOcr
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

sealed interface OcrUpdate {
    val page: OcrPage

    /** The text around the aim, shown while the whole image is still being read. A [Final] update always follows. */
    data class Draft(override val page: OcrPage) : OcrUpdate

    /** The text of the whole image. */
    data class Final(override val page: OcrPage) : OcrUpdate
}

/**
 * Reads a screen on the device ([DeviceOcr]: an engine with downloaded models), the text around the aim first.
 *
 * The device first reads a band around the aim ([FocusBand]), and another one when the aim has moved out of it meanwhile,
 * so the word under the aim has a [OcrUpdate.Draft] long before the whole screen, the [OcrUpdate.Final], is read.
 */
@Singleton
class CompositeOcr internal constructor(
    private val device: OcrEngine,
    private val clock: () -> Long = System::currentTimeMillis,
    private val heightOf: (Bitmap) -> Int = Bitmap::getHeight,
    private val cropRows: (Bitmap, IntRange) -> Bitmap = { image, rows ->
        Bitmap.createBitmap(image, 0, rows.first, image.width, rows.last - rows.first + 1)
    },
    private val copyOf: (Bitmap) -> Bitmap = { it.copy(it.config ?: Bitmap.Config.ARGB_8888, false) },
    private val release: (Bitmap) -> Unit = Bitmap::recycle,
    /** Where images are copied and cropped, off the collector's (main) thread. */
    private val worker: CoroutineContext = Dispatchers.Default,
    /** What reads a language on the device, now and after each change ([DeviceOcr.activeUpdates]). */
    private val deviceModels: (Language) -> Flow<Any?> = { emptyFlow() },
) {
    @Inject
    constructor(device: DeviceOcr) : this(device, deviceModels = device::activeUpdates)

    /**
     * Fails with [NoDeviceOcrException] when no downloaded model reads [language].
     *
     * @param focus the aim's row in [image] at the moment, or null without an aim.
     * @return pages with their words as [language] writes them ([inLanguage]).
     */
    fun recognize(image: Bitmap, language: Language, focus: () -> Float? = { null }): Flow<OcrUpdate> = channelFlow {
        if (!device.reads(language)) throw NoDeviceOcrException()
        // The device cannot be stopped once it runs, so it reads its own copy outside this flow: a cancelled flow ends
        // at once while the device finishes, and the copy is freed once the device no longer reads it. Started at once,
        // so a scan cancelled before the reading would have run still frees the copy.
        val copy = copyOnWorker(image)
        val reading = CoroutineScope(coroutineContext.minusKey(Job)).async(start = CoroutineStart.UNDISPATCHED) {
            try {
                runCatching { recognizeOnDevice(copy, language, focus) { send(OcrUpdate.Draft(it)) } }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "On-device OCR failed", it.redacted()) }
            } finally {
                release(copy)
            }
        }
        try {
            send(OcrUpdate.Final(reading.await().getOrThrow()))
        } finally {
            reading.cancel()
        }
    }.map { update ->
        when (update) {
            is OcrUpdate.Draft -> update.copy(page = update.page.inLanguage(language))
            is OcrUpdate.Final -> update.copy(page = update.page.inLanguage(language))
        }
    }

    /** [image] copied on [worker]. A scan cancelled meanwhile drops what withContext returns, so the copy is freed here. */
    private suspend fun copyOnWorker(image: Bitmap): Bitmap {
        var copy: Bitmap? = null
        try {
            return withContext(worker) { copyOf(image).also { copy = it } }
        } catch (e: CancellationException) {
            copy?.let(release)
            throw e
        }
    }

    /** The bands around the aim, each given to [draft] with those before it, then the whole image, which is returned. */
    private suspend fun recognizeOnDevice(
        image: Bitmap,
        language: Language,
        focus: () -> Float?,
        draft: suspend (OcrPage) -> Unit,
    ): OcrPage {
        val height = heightOf(image)
        val done = mutableListOf<IntRange>()
        var bands: OcrPage? = null
        while (done.size < MAX_FOCUS_BANDS) {
            val rows = FocusBand.next(height, focus(), done) ?: break
            val started = clock()
            val crop = withContext(worker) { cropRows(image, rows) }
            val band = try {
                device.recognize(crop, language)
            } finally {
                if (crop !== image) release(crop)
            }
            Log.d(TAG, "On-device model, band: ${band.paragraphs.size} paragraphs in ${clock() - started} ms")
            val placed = band.offset(0f, rows.first.toFloat()).copy(height = height)
            bands = bands?.let(placed::withMissingFrom) ?: placed
            done += rows
            draft(bands)
        }
        val started = clock()
        return device.recognize(image, language).also {
            Log.d(TAG, "On-device model: ${it.paragraphs.size} paragraphs in ${clock() - started} ms")
        }
    }

    /** Unloads the on-device model when it is turned off; a later scan loads it again. */
    fun releaseOnDevice() {
        device.release()
        Log.i(TAG, "Released the on-device model")
    }

    /** Emits each time another on-device model takes over reading [language]: chosen, installed or deleted. */
    fun deviceModelChanges(language: Language): Flow<Unit> = deviceModels(language).drop(1).map { }

    /** Loads the on-device model for [language], which would otherwise delay the first draft. */
    suspend fun warmUp(language: Language) {
        if (!device.reads(language)) return
        val image = Bitmap.createBitmap(WARM_UP_SIZE, WARM_UP_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val started = SystemClock.elapsedRealtime()
            device.recognize(image, language)
            Log.i(TAG, "On-device recognition for ${language.code} warmed up in ${SystemClock.elapsedRealtime() - started} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "On-device OCR warm-up failed", e.redacted())
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val TAG = "CompositeOcr"
        const val MAX_FOCUS_BANDS = 3
        const val WARM_UP_SIZE = 32
    }
}
