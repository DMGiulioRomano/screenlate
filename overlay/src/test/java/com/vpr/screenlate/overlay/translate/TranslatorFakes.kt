package com.vpr.screenlate.overlay.translate

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dev.davidv.translator.ITranslationCallback
import dev.davidv.translator.ITranslationService
import dev.davidv.translator.TranslationError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Offline Translator as it is on a phone: installed or not, with the right signature or not. */
internal class FakeTranslatorApp(state: TranslatorAppState = TranslatorAppState.TRUSTED) : TranslatorApp {
    override val states = MutableStateFlow(state)

    /** Runs before each check of the state. */
    var onCheck: () -> Unit = {}

    override fun state(): TranslatorAppState {
        onCheck()
        return states.value
    }
}

/** Offline Translator's service, which does with each request what [answer] says. */
internal class FakeTranslatorService(
    var answer: (request: Request) -> Unit = { it.callback.onTranslationResult("<${it.to}> ${it.html}") },
) : ITranslationService {
    class Request(val html: String?, val from: String?, val to: String?, val callback: ITranslationCallback)

    val requests = mutableListOf<Request>()

    /** Calls of the method that writes the translated text to the phone's log. */
    var loggedCalls = 0

    override fun translate(textToTranslate: String?, fromLanguage: String?, toLanguage: String?, callback: ITranslationCallback?) {
        loggedCalls++
        throw AssertionError("translate() writes the translation to the phone's log")
    }

    override fun translateHtml(html: String?, fromLanguage: String?, toLanguage: String?, callback: ITranslationCallback?) {
        // As the real one does, which then never answers.
        if (html == null || callback == null) return
        val request = Request(html, fromLanguage, toLanguage, callback)
        requests += request
        answer(request)
    }

    override fun asBinder() = null
}

internal fun ITranslationCallback.fail(type: Byte, language: String? = null, message: String? = null) =
    onTranslationError(
        TranslationError().also {
            it.type = type
            it.language = language
            it.message = message
        },
    )

/** Connects to [service] at once unless a test says otherwise. */
internal class FakeConnector(private val service: ITranslationService) : TranslatorConnector {
    /** What the system does with a request to connect; null refuses it. */
    var onConnect: (TranslatorConnector.Listener) -> Unit? = { it.onConnected(service) }

    var connections = 0
        private set
    var open = 0
        private set
    private var listener: TranslatorConnector.Listener? = null

    override fun connect(listener: TranslatorConnector.Listener): TranslatorConnector.Connection? {
        connections++
        onConnect(listener) ?: return null
        this.listener = listener
        open++
        return TranslatorConnector.Connection { open-- }
    }

    /** The service's process ends. */
    fun die() = checkNotNull(listener).onLost()

    /** The system starts the service again by itself, as it does while an app is connected. */
    fun comeBack() = checkNotNull(listener).onConnected(service)
}

internal class MemoryDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { state.value = it }
}
