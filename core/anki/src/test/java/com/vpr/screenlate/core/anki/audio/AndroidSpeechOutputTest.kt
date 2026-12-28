package com.vpr.screenlate.core.anki.audio

import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test

class AndroidSpeechOutputTest {
    private class FakeTtsEngine(
        private val rejectListener: Boolean = false,
        private val offlineAvailable: Boolean = true,
    ) : TtsEngine {
        /** The phone's default engine is another one now. */
        @Volatile var replaced = false

        /** The engine's process is gone: calls fail and nothing is reported any more. */
        @Volatile var closed = false
        val spoken = CopyOnWriteArrayList<String>()
        val shutdowns = AtomicInteger(0)
        val offlineLanguagesSet = CopyOnWriteArrayList<Locale>()
        @Volatile var selectedOfflineVoice = false

        override fun setOnUtteranceProgressListener(listener: UtteranceProgressListener) {
            check(!rejectListener)
        }
        override fun setOfflineLanguage(locale: Locale): Boolean {
            offlineLanguagesSet += locale
            selectedOfflineVoice = offlineAvailable && !closed
            return selectedOfflineVoice
        }
        override fun hasOfflineVoice(): Boolean = selectedOfflineVoice
        override fun isDefault(): Boolean = !replaced
        override fun isConnected(): Boolean = !closed
        override fun setAudioAttributes(attributes: AudioAttributes?) = Unit
        override fun synthesizeToFile(text: String, params: Bundle, file: File, utteranceId: String): Int = result()
        override fun speak(text: String, queueMode: Int, params: Bundle, utteranceId: String): Int {
            spoken += text
            return result()
        }
        override fun stop(): Int = result()
        private fun result() = if (closed) TextToSpeech.ERROR else TextToSpeech.SUCCESS
        override fun shutdown() {
            shutdowns.incrementAndGet()
        }
    }

    @Test
    fun `only installed voices that need no network are used`() = runBlocking {
        for (installed in listOf(false, true)) {
            val engine = FakeTtsEngine(offlineAvailable = installed)
            val output = AndroidSpeechOutput(
                createEngine = { onInit -> engine.also { onInit(TextToSpeech.SUCCESS) } },
                audioAttributes = { null },
            )

            assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isEqualTo(installed)
            assertThat(engine.offlineLanguagesSet).isNotEmpty()
        }
    }

    @Test
    fun `a voice that turns out to need a network after preparation reads and records nothing`() = runBlocking {
        val engine = FakeTtsEngine()
        val output = AndroidSpeechOutput(
            createEngine = { onInit -> engine.also { onInit(TextToSpeech.SUCCESS) } },
            audioAttributes = { null },
            maxInputLength = { 4000 },
        )

        assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isTrue()
        engine.selectedOfflineVoice = false
        assertThat(withTimeoutOrNull(2000) { output.speak("sample", 1f, { true }, {}) }).isFalse()
        assertThat(withTimeoutOrNull(2000) { output.synthesize("sample", File("unused.wav")) { true } }).isFalse()
    }

    @Test
    fun `synchronous success before listener setup does not publish an unusable engine`() = runBlocking {
        val attempts = AtomicInteger()
        val rejected = FakeTtsEngine(rejectListener = true)
        val ready = FakeTtsEngine()
        val output = AndroidSpeechOutput(
            createEngine = { onInit ->
                onInit(TextToSpeech.SUCCESS)
                if (attempts.getAndIncrement() == 0) rejected else ready
            },
            audioAttributes = { null },
        )
        assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isFalse()
        assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isTrue()
        assertThat(rejected.shutdowns.get()).isEqualTo(1)
        assertThat(rejected.offlineLanguagesSet).isEmpty()
        assertThat(ready.offlineLanguagesSet).isNotEmpty()
    }

    @Test
    fun `cold start timeout resets initialization so a subsequent prepare succeeds`() = runBlocking {
        val created = CopyOnWriteArrayList<FakeTtsEngine>()
        val callbacks = CopyOnWriteArrayList<(Int) -> Unit>()
        val firstCreated = CountDownLatch(1)
        val output = AndroidSpeechOutput(
            createEngine = { onInit ->
                val engine = FakeTtsEngine()
                created += engine
                callbacks += onInit
                if (created.size == 1) {
                    firstCreated.countDown()
                } else {
                    onInit(TextToSpeech.SUCCESS)
                }
                engine
            },
            maxInputLength = { 4000 },
            audioAttributes = { null },
        )

        val timedOut = withTimeoutOrNull(150) {
            output.prepare(Language.ENGLISH) { true }
        }
        assertThat(timedOut).isNull()
        assertThat(firstCreated.await(2, TimeUnit.SECONDS)).isTrue()

        // Stale callback from the timed-out engine must be ignored and never brick the next attempt.
        callbacks.first().invoke(TextToSpeech.SUCCESS)

        val recovered = withTimeoutOrNull(2000) {
            output.prepare(Language.ENGLISH) { true }
        }
        assertThat(recovered).isTrue()
        assertThat(created).hasSize(2)
        assertThat(created[0].shutdowns.get()).isAtLeast(1)
        assertThat(created[1].offlineLanguagesSet).isNotEmpty()
    }

    /** Speech output whose engines are kept in the order they were created. */
    private class Engines(private val create: () -> FakeTtsEngine = { FakeTtsEngine() }) {
        val created = CopyOnWriteArrayList<FakeTtsEngine>()
        val output = AndroidSpeechOutput(
            createEngine = { onInit -> create().also { created += it; onInit(TextToSpeech.SUCCESS) } },
            maxInputLength = { 4000 },
            audioAttributes = { null },
        )

        suspend fun prepare() = withTimeoutOrNull(2000) { output.prepare(Language.CHINESE) { true } }
        suspend fun speak(finished: () -> Unit = {}) = withTimeoutOrNull(2000) { output.speak("sample", 1f, { true }, finished) }
    }

    @Test
    fun `one engine serves every reading while it stays the default`() = runBlocking {
        val engines = Engines()

        repeat(3) { assertThat(engines.prepare()).isTrue() }

        assertThat(engines.created).hasSize(1)
        assertThat(engines.created.single().shutdowns.get()).isEqualTo(0)
    }

    @Test
    fun `after the default engine changes the next reading uses the new one`() = runBlocking {
        val engines = Engines()
        assertThat(engines.prepare()).isTrue()

        engines.created.single().replaced = true
        assertThat(engines.prepare()).isTrue()
        assertThat(engines.speak()).isTrue()

        val (old, new) = engines.created
        assertThat(old.shutdowns.get()).isEqualTo(1)
        assertThat(old.spoken).isEmpty()
        assertThat(new.spoken).isEqualTo(listOf("sample"))
    }

    @Test
    fun `after the engine closes the next reading connects again`() = runBlocking {
        val engines = Engines()
        assertThat(engines.prepare()).isTrue()

        engines.created.single().closed = true
        assertThat(engines.prepare()).isTrue()
        assertThat(engines.speak()).isTrue()

        val (old, new) = engines.created
        assertThat(old.shutdowns.get()).isEqualTo(1)
        assertThat(old.spoken).isEmpty()
        assertThat(new.spoken).isEqualTo(listOf("sample"))
    }

    @Test
    fun `an engine that keeps closing is tried again only once per reading`() = runBlocking {
        val engines = Engines { FakeTtsEngine().apply { closed = true } }

        assertThat(engines.prepare()).isFalse()

        assertThat(engines.created).hasSize(2)
    }

    @Test
    fun `a language the engine cannot read does not restart it`() = runBlocking {
        val engines = Engines { FakeTtsEngine(offlineAvailable = false) }

        assertThat(engines.prepare()).isFalse()

        assertThat(engines.created).hasSize(1)
        assertThat(engines.created.single().shutdowns.get()).isEqualTo(0)
    }

    @Test
    fun `an engine that replaces another still reads only with installed voices`() = runBlocking {
        val changes = listOf<FakeTtsEngine.() -> Unit>({ replaced = true }, { closed = true })
        for (change in changes) for (installed in listOf(false, true)) {
            var first = true
            val engines = Engines {
                FakeTtsEngine(offlineAvailable = first || installed).also { first = false }
            }
            assertThat(engines.prepare()).isTrue()

            engines.created.single().change()
            assertThat(engines.prepare()).isEqualTo(installed)
            assertThat(engines.speak()).isEqualTo(installed)

            assertThat(engines.created).hasSize(2)
            assertThat(engines.created.last().offlineLanguagesSet).isNotEmpty()
        }
    }

    @Test
    fun `stopping an engine that closed while reading ends the reading`() = runBlocking {
        val engines = Engines()
        val finished = AtomicInteger()
        assertThat(engines.prepare()).isTrue()
        assertThat(engines.speak { finished.incrementAndGet() }).isTrue()

        engines.created.single().closed = true

        assertThat(withTimeoutOrNull(1000) { engines.output.stop() }).isTrue()
        assertThat(finished.get()).isEqualTo(1)
        assertThat(engines.prepare()).isTrue()
        assertThat(engines.created).hasSize(2)
    }

    @Test
    fun `an engine that closes after accepting stop does not block later readings`() = runBlocking {
        val engines = Engines()
        assertThat(engines.prepare()).isTrue()
        assertThat(engines.speak()).isTrue()
        // The fake never reports the end of the reading, as an engine that closed right after Stop.
        assertThat(engines.output.stop()).isFalse()

        engines.created.single().closed = true

        assertThat(withTimeoutOrNull(1000) { engines.output.stop() }).isTrue()
    }
}
