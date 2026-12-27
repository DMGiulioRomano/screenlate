package com.vpr.screenlate.core.ocr.model

import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.ocr.NoDeviceOcrException
import com.vpr.screenlate.core.ocr.OcrEngine
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrPage
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

// The test scheduler's runCurrent is experimental API.
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceOcrTest {
    private class FakeModelEngine(override val id: String) : ModelOcrEngine {
        var seen: List<String> = emptyList()
        var releases = 0

        override suspend fun recognize(image: Bitmap, language: Language, model: InstalledOcrModel, required: List<InstalledOcrModel>): OcrPage {
            seen = listOf(model.id) + required.map { it.id }
            return OcrPage(1, 1, emptyList(), OcrEngineType.DEVICE_MODEL)
        }

        override fun release() { releases++ }
    }

    private val paddle = FakeModelEngine("paddle")
    private val tesseract = FakeModelEngine("tesseract")
    private var installed = emptyList<InstalledOcrModel>()
    private var chosen: String? = null
    private val listed = mapOf(
        Language.ENGLISH to listOf(LanguageModel("tesseract-fast-eng", "tesseract"), LanguageModel("paddle-latin", "paddle", listOf("paddle-detector"))),
        Language.RUSSIAN to listOf(
            LanguageModel("paddle-cyrillic", "paddle", listOf("paddle-detector"), recommended = true),
            LanguageModel("tesseract-fast-rus", "tesseract"),
            LanguageModel("onnx-rus", "onnx"),
        ),
    )
    private val device = DeviceOcr(
        setOf(paddle, tesseract),
        { installed },
        { listed[it].orEmpty() },
        { chosen },
    )

    /** The engines are fakes and never look at the image; the Android stub cannot be constructed normally. */
    private val image: Bitmap = unsafe().allocateInstance(Bitmap::class.java) as Bitmap

    private fun unsafe(): sun.misc.Unsafe =
        sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe

    private fun install(vararg ids: String) {
        installed = ids.map { InstalledOcrModel(it, "1", it.substringBefore('-'), File(it)) }
    }

    @Test
    fun pinnedAttemptKeepsItsModelAndInstalledFilesThroughChanges() = runTest {
        install("tesseract-fast-eng", "paddle-latin", "paddle-detector")
        chosen = "paddle-latin"
        var holds = 0
        var released = 0
        val pinnedDevice = DeviceOcr(setOf(paddle, tesseract),
            { installed }, { listed[it].orEmpty() }, { chosen }, hold = { ids ->
                assertThat(ids.map(InstalledOcrModel::id)).containsExactly("paddle-latin", "paddle-detector").inOrder()
                holds++
                AutoCloseable { released++ }
            })
        val pin = pinnedDevice.pin(Language.ENGLISH, "paddle-latin")!!
        chosen = "tesseract-fast-eng"
        installed = emptyList()
        pin.engine.recognize(image, Language.ENGLISH)
        assertThat(pin.modelId).isEqualTo("paddle-latin")
        assertThat(paddle.seen).containsExactly("paddle-latin", "paddle-detector").inOrder()
        assertThat(holds).isEqualTo(1)
        assertThat(released).isEqualTo(0)
        pin.close()
        pin.close()
        assertThat(released).isEqualTo(1)
    }

    @Test
    fun cacheReleaseWaitsForTheLastPinnedAttempt() = runTest {
        install("tesseract-fast-eng")
        val first = device.pin(Language.ENGLISH, "tesseract-fast-eng")!!
        val second = device.pin(Language.ENGLISH, "tesseract-fast-eng")!!
        device.release()
        assertThat(tesseract.releases).isEqualTo(0)
        first.close()
        assertThat(tesseract.releases).isEqualTo(0)
        second.close()
        assertThat(tesseract.releases).isEqualTo(1)
    }

    @Test
    fun aScanAfterTheReleaseRequestKeepsTheEnginesLoadedPastThePinnedAttempt() = runTest {
        install("tesseract-fast-eng")
        val pin = device.pin(Language.ENGLISH, "tesseract-fast-eng")!!
        device.release()
        device.recognize(image, Language.ENGLISH)
        pin.close()
        assertThat(tesseract.releases).isEqualTo(0)
        device.release()
        assertThat(tesseract.releases).isEqualTo(1)
    }

    @Test
    fun aPinnedAttemptVerifiesItsFailingModelOnce() = runTest {
        val failing = object : ModelOcrEngine {
            override val id = "paddle"

            override suspend fun recognize(image: Bitmap, language: Language, model: InstalledOcrModel, required: List<InstalledOcrModel>): OcrPage =
                throw IllegalStateException("unreadable model")
        }
        val verified = mutableListOf<List<String>>()
        install("paddle-cyrillic", "paddle-detector")
        val device = DeviceOcr(
            setOf(failing), { installed }, { listed[it].orEmpty() }, { chosen },
            verify = { verified += it.map(InstalledOcrModel::id) },
        )
        val pin = device.pin(Language.RUSSIAN, "paddle-cyrillic")!!
        repeat(3) {
            assertThrows(IllegalStateException::class.java) { kotlinx.coroutines.runBlocking { pin.engine.recognize(image, Language.RUSSIAN) } }
        }
        pin.close()
        assertThat(verified).containsExactly(listOf("paddle-cyrillic", "paddle-detector"))
    }

    @Test
    fun retryPinDoesNotSilentlySwitchToAnotherModel() = runTest {
        install("tesseract-fast-eng")
        assertThat(device.pin(Language.ENGLISH, "paddle-latin")).isNull()
        // A photo ML Kit began cannot go on with what replaced it.
        assertThat(device.pin(Language.ENGLISH, OcrModelChoices.ML_KIT)).isNull()
        assertThat(device.pin(Language.ENGLISH, "tesseract-fast-eng")!!.modelId).isEqualTo("tesseract-fast-eng")
    }

    @Test
    fun `a language that chose ml kit reads with its default model`() = runTest {
        chosen = "mlkit"
        assertThat(device.reads(Language.ENGLISH)).isFalse()

        install("tesseract-fast-eng", "paddle-latin", "paddle-detector")
        assertThat(device.recognize(image, Language.ENGLISH).engine).isEqualTo(OcrEngineType.DEVICE_MODEL)
        assertThat(paddle.seen).containsExactly("paddle-latin", "paddle-detector").inOrder()

        chosen = "tesseract-fast-eng"
        device.recognize(image, Language.ENGLISH)
        assertThat(tesseract.seen).containsExactly("tesseract-fast-eng")
        assertThat(device.active(Language.ENGLISH)?.id).isEqualTo("tesseract-fast-eng")
    }

    @Test
    fun `a language needs a listed model with everything it requires`() = runTest {
        assertThat(device.reads(Language.RUSSIAN)).isFalse()
        assertThrows(NoDeviceOcrException::class.java) { kotlinx.coroutines.runBlocking { device.recognize(image, Language.RUSSIAN) } }

        // Without the detector the recommended model cannot read; a model of an engine the app lacks never can.
        install("paddle-cyrillic", "onnx-rus")
        assertThat(device.reads(Language.RUSSIAN)).isFalse()

        install("paddle-cyrillic", "paddle-detector", "tesseract-fast-rus")
        assertThat(device.reads(Language.RUSSIAN)).isTrue()
        device.recognize(image, Language.RUSSIAN)
        assertThat(paddle.seen).containsExactly("paddle-cyrillic", "paddle-detector").inOrder()

        chosen = "tesseract-fast-rus"
        device.recognize(image, Language.RUSSIAN)
        assertThat(tesseract.seen).containsExactly("tesseract-fast-rus")
    }

    @Test
    fun `the choice falls back to the recommended model, then any usable one`() {
        val fast = LanguageModel("fast", "tesseract")
        val best = LanguageModel("best", "tesseract", recommended = true)
        val models = listOf(fast, best)
        fun select(chosen: String?, vararg usable: LanguageModel) = selectDeviceModel(chosen, models) { it in usable }?.id

        assertThat(select("fast", fast, best)).isEqualTo("fast")
        assertThat(select(null, fast, best)).isEqualTo("best")
        assertThat(select(null, fast)).isEqualTo("fast")
        assertThat(select("gone", fast, best)).isEqualTo("best")
        assertThat(select("mlkit", fast)).isEqualTo("fast")
        assertThat(select(null)).isNull()
    }

    @Test
    fun `without a choice the recommended model reads, then paddle, then the first one`() {
        val fast = LanguageModel("fast", "tesseract")
        val best = LanguageModel("best", "tesseract", recommended = true)
        val v6 = LanguageModel("v6", "paddle")
        val latin = LanguageModel("latin", "paddle", recommended = true)
        fun default(vararg models: LanguageModel) = selectDeviceModel(null, models.toList()) { true }?.id

        assertThat(default(fast, v6)).isEqualTo("v6")
        assertThat(default(fast, best, v6)).isEqualTo("best")
        // Some languages recommend every model as good as the best one.
        assertThat(default(fast, best, v6, latin)).isEqualTo("latin")
        assertThat(default(fast, fast.copy(id = "slow"))).isEqualTo("fast")
    }

    @Test
    fun `a model deleted before the scan holds it gives way to the next one`() = runTest {
        install("paddle-cyrillic", "paddle-detector", "tesseract-fast-rus")
        var refused = 0
        val device = DeviceOcr(
            setOf(paddle, tesseract), { installed }, { listed[it].orEmpty() }, { chosen },
            hold = { models ->
                if (models.any { it.id == "paddle-cyrillic" }) {
                    refused++
                    installed = installed.filterNot { it.id == "paddle-cyrillic" }
                    null
                } else {
                    AutoCloseable {}
                }
            },
        )
        device.recognize(image, Language.RUSSIAN)
        assertThat(refused).isEqualTo(1)
        assertThat(tesseract.seen).containsExactly("tesseract-fast-rus")
    }

    @Test
    fun `a model is held while it reads and verified when its engine fails`() = runTest {
        val failing = object : ModelOcrEngine {
            override val id = "paddle"

            override suspend fun recognize(image: Bitmap, language: Language, model: InstalledOcrModel, required: List<InstalledOcrModel>): OcrPage =
                throw IllegalStateException("unreadable model")
        }
        val held = mutableListOf<String>()
        var closed = 0
        val verified = mutableListOf<List<String>>()
        install("paddle-cyrillic", "paddle-detector")
        val device = DeviceOcr(
            setOf(failing), { installed }, { listed[it].orEmpty() }, { chosen },
            hold = { models ->
                held += models.map(InstalledOcrModel::id)
                AutoCloseable { closed++ }
            },
            verify = { verified += it.map(InstalledOcrModel::id) },
        )
        assertThrows(IllegalStateException::class.java) { kotlinx.coroutines.runBlocking { device.recognize(image, Language.RUSSIAN) } }
        assertThat(held).containsExactly("paddle-cyrillic", "paddle-detector").inOrder()
        assertThat(closed).isEqualTo(1)
        assertThat(verified).containsExactly(listOf("paddle-cyrillic", "paddle-detector"))
    }

    @Test
    fun `the active model is told again only when another one takes over`() = runTest {
        val changes = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }
        val device = DeviceOcr(
            setOf(paddle, tesseract), { installed }, { listed[it].orEmpty() }, { chosen },
            changes = { changes },
        )
        val seen = mutableListOf<String?>()
        val job = launch { device.activeUpdates(Language.ENGLISH).collect { seen += it?.id } }
        runCurrent()
        install("paddle-latin", "paddle-detector")
        changes.emit(Unit)
        runCurrent()
        // Installed but not chosen: the same model still reads, so nothing new is told.
        install("paddle-latin", "paddle-detector", "tesseract-fast-eng")
        changes.emit(Unit)
        runCurrent()
        chosen = "tesseract-fast-eng"
        changes.emit(Unit)
        runCurrent()
        installed = emptyList()
        changes.emit(Unit)
        runCurrent()
        job.cancel()
        assertThat(seen).containsExactly(null, "paddle-latin", "tesseract-fast-eng", null).inOrder()
    }
}
