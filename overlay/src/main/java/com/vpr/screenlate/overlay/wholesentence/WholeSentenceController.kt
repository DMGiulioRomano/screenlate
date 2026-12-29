package com.vpr.screenlate.overlay.wholesentence

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.vpr.screenlate.core.anki.audio.AudioPlayer
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.TextPosition
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.translate.SentenceTranslation
import com.vpr.screenlate.overlay.translate.forWholeSentence
import com.vpr.screenlate.overlay.web.LookupPage
import com.vpr.screenlate.overlay.web.PageState
import com.vpr.screenlate.overlay.web.PageTheme
import com.vpr.screenlate.overlay.web.noResultsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The view of a whole Chinese sentence on a [LookupPage]: it opens with the text and is filled as the words are read.
 * Every view has its own request number, so what comes for one the page no longer has is dropped there.
 *
 * Called on the main thread; neither the sentence nor its words are logged.
 */
class WholeSentenceController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val page: LookupPage,
    private val lookup: DictionaryLookup,
    player: AudioPlayer,
    private val translation: SentenceTranslation,
    private val onTranslated: (sentence: String, translation: String) -> Unit,
    isShowing: () -> Boolean,
) {
    private val listening = SentenceListening(
        scope = scope,
        isShowing = isShowing,
        play = { pronunciation, canStart, onEnded -> player.play(pronunciation, canStart, onEnded) },
        stop = { player.stop() },
        show = page::setSentenceListening,
        onNoVoice = { Toast.makeText(context, R.string.audio_no_voice, Toast.LENGTH_SHORT).show() },
    )
    private var requests = 0
    private var job: Job? = null
    private var translationJob: Job? = null

    /** The page has the view, on top or under an entry opened from it. */
    var isOpen = false
        private set

    /**
     * @param lang the script of [text], as in the results of its words.
     * @param show puts the view with the given state on the page.
     */
    fun open(text: String, language: Language, lang: String?, theme: PageTheme, show: (String) -> Unit) {
        close()
        val request = ++requests
        isOpen = true
        show(PageState.wholeSentence(context, theme, text, lang, request))
        job = scope.launch {
            val read = withContext(Dispatchers.Default) {
                try {
                    read(text, language) { partly -> withContext(Dispatchers.Main) { page.showWholeSentence(request, partly) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Reading a sentence failed", e.redacted())
                    done(message = context.getString(R.string.overlay_no_results))
                }
            }
            page.showWholeSentence(request, read)
        }
        // On its own, so the words never wait for it.
        translationJob = scope.launch {
            translation.forWholeSentence(context::getString, text, language) { page.showSentenceTranslation(request, it) }
                ?.let { onTranslated(text, it) }
        }
    }

    private suspend fun read(text: String, language: Language, onProgress: suspend (JsonElement) -> Unit): JsonElement {
        lookup.noTermDictionary(language)?.let { return done(message = context.getString(noResultsText(it))) }
        val reader = WholeSentenceReader(language.support, lookup.termDictionaries(language), lookup.frequencyModes()) { start ->
            lookup.lookup(start, language, scanLength = WholeSentenceReader.MAX_WORD_LENGTH, extraEntries = false, allResults = true)
        }
        return done(reader.read(text) { onProgress(json(it)) })
    }

    private fun json(read: WholeSentence): JsonObject = Json.encodeToJsonElement(WholeSentence.serializer(), read).jsonObject

    private fun done(read: WholeSentence = WholeSentence(), message: String? = null) =
        JsonObject(json(read) + mapOf("done" to JsonPrimitive(true), "message" to JsonPrimitive(message)))

    fun toggleListening(request: Int, text: String, language: Language) = listening.toggle(request, text, language)

    /** Something else covers the view. */
    fun stopListening() = listening.cancel()

    /** The view is gone: another word was pointed at, or the popup closed. */
    fun close() {
        isOpen = false
        job?.cancel()
        job = null
        translationJob?.cancel()
        translationJob = null
        listening.cancel()
    }

    companion object {
        private const val TAG = "WholeSentence"

        /** Whether [sentence] has something to read, in a language this view knows. */
        fun canRead(sentence: String, language: Language): Boolean = language.support.hasChineseTools && ChineseText.hasHan(sentence)

        /** The sentence around the word at [position], joined where it is broken over lines. */
        fun sentenceAt(layout: TextLayout, position: TextPosition, matchedCodePoints: Int, language: Language): String =
            BrokenSentence.around(layout, position, matchedCodePoints, language).trim()

        /** Opens the system's share sheet with [text]. */
        fun share(context: Context, text: String) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(chooser) }.onFailure { Log.w(TAG, "System share sheet failed", it.redacted()) }
        }
    }
}
