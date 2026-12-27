package com.vpr.screenlate.core.ocr

import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.geometry.Box
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test

// The test scheduler's clock is experimental API.
@OptIn(ExperimentalCoroutinesApi::class)
class CompositeOcrTest {

    /** Answers after [latency] with a one-line page, or fails with [error]. */
    private class FakeEngine(var latency: Duration) : OcrEngine {
        override val type = OcrEngineType.DEVICE_MODEL
        var calls = 0
        var error: Throwable? = null
        var readsLanguage = true

        override fun reads(language: Language) = readsLanguage

        override suspend fun recognize(image: Bitmap, language: Language): OcrPage {
            calls++
            delay(latency)
            error?.let { throw it }
            val box = Box(0f, 0f, 100f, 20f)
            val line = OcrLine(listOf(OcrWord("$calls", "", box)), box, vertical = false)
            return OcrPage(100, 100, listOf(OcrParagraph(listOf(line))), type)
        }
    }

    private val device = FakeEngine(200.milliseconds)

    /** The rows cropped so far. */
    private val crops = mutableListOf<IntRange>()

    /** A 2000-row image whose bands the fake engine reads as any image. */
    private val ocr = CompositeOcr(
        device,
        { 0L },
        heightOf = { 2000 },
        cropRows = { image, rows -> image.also { crops += rows } },
        copyOf = { it },
        release = {},
        worker = EmptyCoroutineContext,
    )

    /** The engines are fakes and never look at the image; the Android stub cannot be constructed normally. */
    private val image: Bitmap = bitmap()

    private fun bitmap() = unsafe().allocateInstance(Bitmap::class.java) as Bitmap

    private fun unsafe(): sun.misc.Unsafe =
        sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe

    /** What each update is and the time it came at. */
    private suspend fun TestScope.timed(focus: () -> Float?): List<Pair<String, Long>> = buildList {
        ocr.recognize(image, Language.JAPANESE, focus).collect { add(it.javaClass.simpleName to testScheduler.currentTime) }
    }

    @Test
    fun `without an aim the whole image is read at once`() = runTest {
        assertThat(timed { null }).containsExactly("Final" to 200L)
        assertThat(device.calls).isEqualTo(1)
        assertThat(crops).isEmpty()
    }

    @Test
    fun `the band around the aim comes before the whole image`() = runTest {
        assertThat(timed { 1000f }).containsExactly("Draft" to 200L, "Final" to 400L).inOrder()
        assertThat(device.calls).isEqualTo(2)
        assertThat(1000 in crops.single()).isTrue()
        assertThat(crops.single().count()).isLessThan(2000 / 4)
    }

    @Test
    fun `a band is placed where it was cut out of the image`() = runTest {
        val draft = ocr.recognize(image, Language.JAPANESE) { 1000f }.toList().first()
        assertThat(draft.page.height).isEqualTo(2000)
        assertThat(draft.page.paragraphs.single().lines.single().box.top).isEqualTo(crops.single().first.toFloat())
    }

    @Test
    fun `an aim that moved away gets its own band, with the earlier one kept`() = runTest {
        val aims = ArrayDeque(listOf(100f, 1500f, 1500f))
        val updates = ocr.recognize(image, Language.JAPANESE) { aims.removeFirstOrNull() ?: 1500f }.toList()
        // Two bands, then the whole image.
        assertThat(updates.map { it is OcrUpdate.Final }).containsExactly(false, false, true).inOrder()
        assertThat(updates[0].page.paragraphs).hasSize(1)
        assertThat(updates[1].page.paragraphs).hasSize(2)
        assertThat(updates[2].page.paragraphs).hasSize(1)
        assertThat(device.calls).isEqualTo(3)
    }

    @Test
    fun `an aim that keeps moving does not hold back the whole image`() = runTest {
        var y = 0f
        val updates = ocr.recognize(image, Language.JAPANESE) { y.also { y += 400f } }.toList()
        assertThat(updates.last()).isInstanceOf(OcrUpdate.Final::class.java)
        assertThat(crops).hasSize(3)
        assertThat(device.calls).isEqualTo(4)
    }

    @Test
    fun `a language no model reads fails the scan`() = runTest {
        device.readsLanguage = false
        val error = runCatching { ocr.recognize(image, Language.ENGLISH).toList() }.exceptionOrNull()
        assertThat(error).isInstanceOf(NoDeviceOcrException::class.java)
        assertThat(device.calls).isEqualTo(0)
    }

    @Test
    fun `a failure of the device fails the scan`() = runTest {
        device.error = IllegalStateException("device")
        val error = runCatching { ocr.recognize(image, Language.JAPANESE).toList() }.exceptionOrNull()
        assertThat(error).isInstanceOf(IllegalStateException::class.java)
        assertThat(error).hasMessageThat().isEqualTo("device")
    }

    @Test
    fun `a timeout of the caller stays a cancellation`() = runTest {
        device.latency = 20.seconds
        val error = runCatching { withTimeout(1.seconds) { ocr.recognize(image, Language.JAPANESE).toList() } }.exceptionOrNull()
        assertThat(error).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `a change of the on-device model is told, not the model at the start`() = runTest {
        val models = MutableStateFlow("tesseract")
        val ocr = CompositeOcr(device, copyOf = { it }, release = {}, worker = EmptyCoroutineContext, deviceModels = { models })
        var changes = 0
        val job = launch { ocr.deviceModelChanges(Language.ENGLISH).collect { changes++ } }
        runCurrent()
        assertThat(changes).isEqualTo(0)
        models.value = "paddle-v6"
        runCurrent()
        assertThat(changes).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun `a cancelled scan ends at once and frees its copy only once the device is done`() = runTest {
        val copy = bitmap()
        val read = mutableListOf<Bitmap>()
        var freedAt: Long? = null
        // Like an engine in native code, which keeps reading after its caller is cancelled.
        val stubborn = object : OcrEngine {
            override val type = OcrEngineType.DEVICE_MODEL

            override suspend fun recognize(image: Bitmap, language: Language): OcrPage {
                read += image
                withContext(NonCancellable) { delay(2.seconds) }
                return OcrPage(100, 100, emptyList(), type)
            }
        }
        val ocr = CompositeOcr(
            stubborn,
            { 0L },
            heightOf = { 100 },
            copyOf = { copy },
            release = { if (it === copy) freedAt = testScheduler.currentTime },
            worker = EmptyCoroutineContext,
        )

        val scan = launch { ocr.recognize(image, Language.JAPANESE).toList() }
        delay(300)
        scan.cancelAndJoin()
        assertThat(testScheduler.currentTime).isEqualTo(300)
        assertThat(freedAt).isNull()

        advanceUntilIdle()
        assertThat(freedAt).isEqualTo(2000)
        assertThat(read).containsExactly(copy)
    }

    @Test
    fun `a copy made as the scan is cancelled is freed`() = runTest {
        // Another dispatcher, so withContext drops its result once the scan is cancelled.
        assertFreedWhenCancelledDuringCopy(StandardTestDispatcher(testScheduler))
        assertThat(device.calls).isEqualTo(0)
    }

    @Test
    fun `a scan cancelled before the device started still frees the copy`() = runTest {
        // The same dispatcher, so the cancelled scan goes on until it waits for the device.
        assertFreedWhenCancelledDuringCopy(EmptyCoroutineContext)
    }

    private suspend fun TestScope.assertFreedWhenCancelledDuringCopy(worker: CoroutineContext) {
        val copy = bitmap()
        val freed = mutableListOf<Bitmap>()
        lateinit var scan: Job
        val ocr = CompositeOcr(
            device,
            { 0L },
            heightOf = { 100 },
            copyOf = {
                scan.cancel()
                copy
            },
            release = { freed += it },
            worker = worker,
        )

        scan = launch { ocr.recognize(image, Language.JAPANESE).toList() }
        scan.join()
        advanceUntilIdle()
        assertThat(freed).containsExactly(copy)
    }
}
