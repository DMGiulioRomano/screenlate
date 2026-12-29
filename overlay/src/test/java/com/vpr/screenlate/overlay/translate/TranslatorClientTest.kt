package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import dev.davidv.translator.ErrorType
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TranslatorClientTest {

    private val app = FakeTranslatorApp()
    private val service = FakeTranslatorService()
    private val connector = FakeConnector(service)
    private val times = TranslatorClient.Times(connectMs = 1_000, answerMs = 5_000, idleMs = 3_000)

    private fun TestScope.client() =
        TranslatorClient(app, connector, backgroundScope, StandardTestDispatcher(testScheduler), times)

    private suspend fun TranslatorClient.ask(html: String = "猫", to: String = "it") = translateHtml(html, "zh", to)

    private fun textOf(answer: TranslatorAnswer) = (answer as TranslatorAnswer.Translated).html

    @After
    fun `the method that logs the text is never used`() {
        assertThat(service.loggedCalls).isEqualTo(0)
    }

    @Test
    fun `a sentence is sent with both languages and comes back translated`() = runTest {
        assertThat(textOf(client().ask("猫"))).isEqualTo("<it> 猫")

        val request = service.requests.single()
        assertThat(listOf(request.html, request.from, request.to)).containsExactly("猫", "zh", "it").inOrder()
    }

    @Test
    fun `each error says what is missing`() = runTest {
        val client = client()
        suspend fun answerTo(fail: (FakeTranslatorService.Request) -> Unit): TranslatorAnswer {
            service.answer = fail
            return client.ask()
        }

        assertThat(answerTo { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE, "Chinese (简体)") })
            .isEqualTo(TranslatorAnswer.SourceMissing)
        assertThat(answerTo { it.callback.fail(ErrorType.UNEXPECTED, message = "Language pair zh -> it not installed") })
            .isEqualTo(TranslatorAnswer.TargetMissing)
        assertThat(answerTo { it.callback.fail(ErrorType.UNEXPECTED, message = "Translation failed: out of memory") })
            .isEqualTo(TranslatorAnswer.Failed)
        assertThat(answerTo { it.callback.fail(ErrorType.UNEXPECTED) }).isEqualTo(TranslatorAnswer.Failed)
        assertThat(answerTo { it.callback.fail(ErrorType.COULD_NOT_DETECT_LANGUAGE) }).isEqualTo(TranslatorAnswer.Failed)
        assertThat(answerTo { it.callback.fail(42) }).isEqualTo(TranslatorAnswer.Failed)
        assertThat(answerTo { it.callback.onTranslationError(null) }).isEqualTo(TranslatorAnswer.Failed)
        assertThat(answerTo { it.callback.onTranslationResult(null) }).isEqualTo(TranslatorAnswer.Failed)
        // The app answered each time, so the connection is good.
        assertThat(connector.connections).isEqualTo(1)
    }

    @Test
    fun `an error is not remembered`() = runTest {
        val client = client()
        service.answer = { it.callback.fail(ErrorType.DETECTED_BUT_UNAVAILABLE) }
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.SourceMissing)

        service.answer = { it.callback.onTranslationResult("Gatto") }
        assertThat(textOf(client.ask())).isEqualTo("Gatto")
    }

    @Test
    fun `a request without an answer ends in time and the next one connects anew`() = runTest {
        val client = client()
        service.answer = {}

        assertThat(client.ask()).isEqualTo(TranslatorAnswer.NoAnswer)
        assertThat(currentTime).isEqualTo(times.answerMs)
        assertThat(connector.open).isEqualTo(0)

        service.answer = { it.callback.onTranslationResult("Gatto") }
        assertThat(textOf(client.ask())).isEqualTo("Gatto")
        assertThat(connector.connections).isEqualTo(2)
    }

    @Test
    fun `an answer that comes late is not the next sentence's`() = runTest {
        val client = client()
        service.answer = {}
        assertThat(client.ask("一")).isEqualTo(TranslatorAnswer.NoAnswer)

        val second = async { client.ask("二") }
        runCurrent()
        assertThat(service.requests.map { it.html }).containsExactly("一", "二").inOrder()
        service.requests[0].callback.onTranslationResult("Uno")
        runCurrent()
        assertThat(second.isCompleted).isFalse()

        service.requests[1].callback.onTranslationResult("Due")
        assertThat(textOf(second.await())).isEqualTo("Due")
        // Nor does a second answer change anything.
        service.requests[1].callback.onTranslationResult("Tre")
        assertThat(textOf(client.ask("二"))).isEqualTo("Due")
    }

    @Test
    fun `a request that is given up leaves the next sentence its own answer`() = runTest {
        val client = client()
        service.answer = {}
        val first = launch { client.ask("一") }
        runCurrent()
        first.cancelAndJoin()

        val second = async { client.ask("二") }
        runCurrent()
        service.requests[0].callback.onTranslationResult("Uno")
        service.requests[1].callback.onTranslationResult("Due")
        assertThat(textOf(second.await())).isEqualTo("Due")
        assertThat(connector.connections).isEqualTo(1)
    }

    @Test
    fun `a connection whose only request was given up is closed`() = runTest {
        val client = client()
        service.answer = {}
        for (connected in listOf(true, false)) {
            if (!connected) connector.onConnect = {}
            val request = launch { client.ask() }
            runCurrent()
            assertThat(connector.open).isEqualTo(1)
            request.cancelAndJoin()

            advanceTimeBy(times.idleMs + 1)
            assertThat(connector.open).isEqualTo(0)
        }
    }

    @Test
    fun `sentences asked one right after the other are sent one at a time, each with its answer`() = runTest {
        val client = client()
        service.answer = {}
        val answers = listOf("一", "二", "三").map { async { client.ask(it) } }
        for ((index, text) in listOf("Uno", "Due", "Tre").withIndex()) {
            runCurrent()
            assertThat(service.requests).hasSize(index + 1)
            service.requests[index].callback.onTranslationResult(text)
        }

        assertThat(answers.map { textOf(it.await()) }).containsExactly("Uno", "Due", "Tre").inOrder()
        assertThat(connector.connections).isEqualTo(1)
    }

    @Test
    fun `when the service dies the request ends at once and the next one connects anew`() = runTest {
        val client = client()
        service.answer = {}
        val request = async { client.ask() }
        runCurrent()
        connector.die()

        assertThat(request.await()).isEqualTo(TranslatorAnswer.NoAnswer)
        assertThat(currentTime).isEqualTo(0)
        assertThat(connector.open).isEqualTo(0)

        service.answer = { it.callback.onTranslationResult("Gatto") }
        assertThat(textOf(client.ask())).isEqualTo("Gatto")
        assertThat(connector.connections).isEqualTo(2)
    }

    @Test
    fun `a connection lost between two requests is not used again, not even when the service is back`() = runTest {
        val client = client()
        client.ask()
        connector.die()
        connector.comeBack()

        assertThat(textOf(client.ask("狗"))).isEqualTo("<it> 狗")
        assertThat(connector.connections).isEqualTo(2)
        assertThat(connector.open).isEqualTo(1)
    }

    @Test
    fun `a service that throws is no answer`() = runTest {
        service.answer = { throw SecurityException("not allowed") }

        assertThat(client().ask()).isEqualTo(TranslatorAnswer.NoAnswer)
        assertThat(currentTime).isEqualTo(0)
        assertThat(connector.open).isEqualTo(0)
    }

    @Test
    fun `without a connection there is no answer`() = runTest {
        val client = client()
        connector.onConnect = { null }
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.NoAnswer)

        // The service exists but gives nothing to talk to.
        connector.onConnect = { it.onLost() }
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.NoAnswer)
        assertThat(currentTime).isEqualTo(0)

        // The system accepts and then nothing happens.
        connector.onConnect = {}
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.NoAnswer)
        assertThat(currentTime).isEqualTo(times.connectMs)

        assertThat(connector.open).isEqualTo(0)
        assertThat(service.requests).isEmpty()
    }

    @Test
    fun `nothing connects before the first request, and the connection closes when nobody asks any more`() = runTest {
        val client = client()
        advanceTimeBy(times.idleMs * 2)
        assertThat(connector.connections).isEqualTo(0)

        client.ask("一")
        advanceTimeBy(times.idleMs - 1)
        client.ask("二")
        advanceTimeBy(times.idleMs - 1)
        assertThat(connector.open).isEqualTo(1)
        advanceTimeBy(2)
        assertThat(connector.open).isEqualTo(0)
        assertThat(connector.connections).isEqualTo(1)

        client.ask("三")
        assertThat(connector.connections).isEqualTo(2)
    }

    @Test
    fun `the same sentence is asked once per connection`() = runTest {
        val client = client()
        client.ask("猫", to = "it")
        client.ask("猫", to = "it")
        assertThat(service.requests).hasSize(1)

        client.ask("猫", to = "en")
        assertThat(service.requests).hasSize(2)

        advanceTimeBy(times.idleMs + 1)
        client.ask("猫", to = "it")
        assertThat(service.requests).hasSize(3)
    }

    @Test
    fun `only a trusted app is connected to`() = runTest {
        val client = client()
        app.states.value = TranslatorAppState.MISSING
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.AppMissing)
        app.states.value = TranslatorAppState.UNTRUSTED
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.AppUntrusted)
        assertThat(connector.connections).isEqualTo(0)

        // Installed while the app is running, then removed again.
        app.states.value = TranslatorAppState.TRUSTED
        assertThat(textOf(client.ask())).isEqualTo("<it> 猫")
        app.states.value = TranslatorAppState.MISSING
        assertThat(client.ask()).isEqualTo(TranslatorAnswer.AppMissing)
        assertThat(connector.open).isEqualTo(0)
    }

    @Test
    fun `an app that takes the place of the trusted one before the connection gets nothing`() = runTest {
        connector.onConnect = {
            app.states.value = TranslatorAppState.UNTRUSTED
            it.onConnected(service)
        }

        assertThat(client().ask()).isEqualTo(TranslatorAnswer.AppUntrusted)
        assertThat(service.requests).isEmpty()
        assertThat(connector.open).isEqualTo(0)
    }

    @Test
    fun `nothing of a request runs on the thread that asks`() = runBlocking {
        val threads = CopyOnWriteArraySet<Thread>()
        app.onCheck = { threads += Thread.currentThread() }
        connector.onConnect = {
            threads += Thread.currentThread()
            it.onConnected(service)
        }
        service.answer = {
            threads += Thread.currentThread()
            it.callback.onTranslationResult("Gatto")
        }
        withRealThreads { assertThat(textOf(it.ask())).isEqualTo("Gatto") }

        assertThat(threads).isNotEmpty()
        assertThat(threads).doesNotContain(Thread.currentThread())
    }

    @Test
    fun `a service that never returns from the call does not hold the request`() = runBlocking {
        val never = CountDownLatch(1)
        service.answer = { never.await() }
        withRealThreads(TranslatorClient.Times(answerMs = 100)) {
            assertThat(it.ask()).isEqualTo(TranslatorAnswer.NoAnswer)
            service.answer = { request -> request.callback.onTranslationResult("Gatto") }
            assertThat(textOf(it.ask())).isEqualTo("Gatto")
        }
        never.countDown()
    }

    private suspend fun withRealThreads(
        times: TranslatorClient.Times = TranslatorClient.Times(),
        test: suspend (TranslatorClient) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            test(TranslatorClient(app, connector, scope, Dispatchers.IO, times))
        } finally {
            scope.cancel()
        }
    }
}
