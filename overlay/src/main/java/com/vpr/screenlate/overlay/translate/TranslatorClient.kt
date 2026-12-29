package com.vpr.screenlate.overlay.translate

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dev.davidv.translator.ErrorType
import dev.davidv.translator.ITranslationCallback
import dev.davidv.translator.ITranslationService
import dev.davidv.translator.TranslationError
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How a request to Offline Translator ended. */
internal sealed interface TranslatorAnswer {
    /** Not a data class: its text must not come out of a `toString()`. */
    class Translated(val html: String) : TranslatorAnswer

    data object AppMissing : TranslatorAnswer

    data object AppUntrusted : TranslatorAnswer

    /** The app cannot read the language of the sentence yet: its model is not downloaded. */
    data object SourceMissing : TranslatorAnswer

    /** The app reads the sentence's language but cannot write the other one yet. */
    data object TargetMissing : TranslatorAnswer

    /** No connection or no answer in time, or the service died. */
    data object NoAnswer : TranslatorAnswer

    data object Failed : TranslatorAnswer
}

/**
 * Asks Offline Translator for translations, one at a time.
 *
 * It connects when there is something to translate and disconnects [Times.idleMs] after the last request, so the other
 * app does not stay in memory. A request that is cancelled or takes too long is given up: the app offers no way to stop
 * it, and the answer it may still send belongs to that request only and is dropped.
 *
 * Neither the texts nor the messages the app sends are ever logged.
 */
@Singleton
internal class TranslatorClient(
    private val app: TranslatorApp,
    private val connector: TranslatorConnector,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val times: Times,
) {
    @Inject
    constructor(app: TranslatorApp, connector: ServiceTranslatorConnector) :
        this(app, connector, CoroutineScope(SupervisorJob() + Dispatchers.Default), Dispatchers.IO, Times())

    /**
     * @property connectMs the app may have to start first.
     * @property answerMs the first translation also loads the models: two of them from Chinese to Italian, which goes
     *   through English.
     */
    data class Times(val connectMs: Long = 10_000, val answerMs: Long = 30_000, val idleMs: Long = 30_000)

    /** Held by the request under way and by whoever closes the connection. */
    private val turn = Mutex()

    /** Guarded by [turn], like [idle]. */
    private var link: Link? = null
    private var idle: Job? = null

    /** Translates [html], written in the language [from], into [to]; both are the app's codes. */
    suspend fun translateHtml(html: String, from: String, to: String): TranslatorAnswer = turn.withLock {
        idle?.cancel()
        try {
            ask(Request(html, from, to))
        } finally {
            if (link != null) closeWhenIdle()
        }
    }

    private suspend fun ask(request: Request): TranslatorAnswer {
        refusal()?.let { return it }
        val link = link?.takeUnless { it.lost.isCompleted } ?: open() ?: return TranslatorAnswer.NoAnswer
        link.answers[request]?.let { return it }
        val service = withTimeoutOrNull(times.connectMs) { link.service.await() }
        if (service == null) {
            Log.w(TAG, "No connection to the translator")
            close()
            return TranslatorAnswer.NoAnswer
        }
        // Another app may have taken the package's place since the first check. From here on a replaced app is a dead
        // process, which gets nothing.
        refusal()?.let { return it }
        val answer = send(service, request, link)
        when (answer) {
            is TranslatorAnswer.Translated -> link.answers[request] = answer
            TranslatorAnswer.NoAnswer -> close()
            else -> Unit
        }
        return answer
    }

    /** Why the app on the phone may not get a sentence; null when it may. */
    private suspend fun refusal(): TranslatorAnswer? {
        val answer = when (withContext(io) { app.state() }) {
            TranslatorAppState.TRUSTED -> return null
            TranslatorAppState.MISSING -> TranslatorAnswer.AppMissing
            TranslatorAppState.UNTRUSTED -> TranslatorAnswer.AppUntrusted
        }
        close()
        return answer
    }

    private suspend fun open(): Link? {
        close()
        // Not cancellable halfway: a connection nobody knows of would never be closed.
        withContext(NonCancellable + io) {
            val opened = Link()
            opened.connection = connector.connect(opened)
            if (opened.connection != null) link = opened
        }
        if (link == null) Log.w(TAG, "The connection to the translator was refused")
        return link
    }

    private suspend fun send(service: ITranslationService, request: Request, link: Link): TranslatorAnswer {
        val answer = CompletableDeferred<TranslatorAnswer>()
        // The call waits for the other app, which may never return: this request can leave it behind.
        scope.launch(io) {
            try {
                service.translateHtml(request.html, request.from, request.to, Callback(answer))
            } catch (e: Exception) {
                Log.w(TAG, "The translator could not be asked", e.redacted())
                answer.complete(TranslatorAnswer.NoAnswer)
            }
        }
        return withTimeoutOrNull(times.answerMs) {
            select {
                answer.onAwait { it }
                link.lost.onAwait { TranslatorAnswer.NoAnswer }
            }
        } ?: TranslatorAnswer.NoAnswer
    }

    private fun closeWhenIdle() {
        idle = scope.launch {
            delay(times.idleMs)
            turn.withLock { close() }
        }
    }

    private suspend fun close() {
        val closing = link ?: return
        link = null
        withContext(NonCancellable + io) { closing.connection?.close() }
    }

    /** Not a data class for the same reason as [TranslatorAnswer.Translated]. */
    private class Request(val html: String, val from: String, val to: String) {
        override fun equals(other: Any?) =
            other is Request && html == other.html && from == other.from && to == other.to

        override fun hashCode() = html.hashCode()
    }

    /** One connection. Once lost it is never used again, even if the system starts the service anew. */
    private class Link : TranslatorConnector.Listener {
        val service = CompletableDeferred<ITranslationService?>()
        val lost = CompletableDeferred<Unit>()

        @Volatile var connection: TranslatorConnector.Connection? = null

        /** What this connection translated last, so a note does not wait for what the screen already shows. */
        val answers = object : LinkedHashMap<Request, TranslatorAnswer>(KEPT_ANSWERS, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Request, TranslatorAnswer>) =
                size > KEPT_ANSWERS
        }

        override fun onConnected(service: ITranslationService) {
            this.service.complete(service)
        }

        override fun onLost() {
            lost.complete(Unit)
            service.complete(null)
        }
    }

    /** Takes the answer to one request; it can come after nobody waits for it any more. */
    private class Callback(private val answer: CompletableDeferred<TranslatorAnswer>) : ITranslationCallback.Stub() {
        override fun onTranslationResult(translatedText: String?) {
            answer.complete(translatedText?.let(TranslatorAnswer::Translated) ?: TranslatorAnswer.Failed)
        }

        override fun onTranslationError(error: TranslationError?) {
            val reason = when (error?.type) {
                ErrorType.DETECTED_BUT_UNAVAILABLE -> TranslatorAnswer.SourceMissing
                // The app has no type of its own for this; its message is in English whatever the phone's language.
                ErrorType.UNEXPECTED ->
                    if (error.message?.contains("not installed") == true) TranslatorAnswer.TargetMissing else TranslatorAnswer.Failed
                else -> TranslatorAnswer.Failed
            }
            answer.complete(reason)
        }
    }

    private companion object {
        const val TAG = "TranslatorClient"
        const val KEPT_ANSWERS = 8
    }
}
