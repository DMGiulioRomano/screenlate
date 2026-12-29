package com.vpr.screenlate.overlay.wholesentence

import com.vpr.screenlate.core.anki.audio.Pronunciation
import com.vpr.screenlate.core.common.Language
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads the sentence of a view aloud with a voice installed on the phone; the button that starts it stops it too.
 *
 * @param play see `AudioPlayer.play`.
 * @param stop ends what [play] started.
 * @param show tells the view of a request whether it is being read.
 */
internal class SentenceListening(
    private val scope: CoroutineScope,
    private val isShowing: () -> Boolean,
    private val play: suspend (Pronunciation, canStart: () -> Boolean, onEnded: () -> Unit) -> Boolean,
    private val stop: suspend () -> Unit,
    private val show: (request: Int, listening: Boolean) -> Unit,
    private val onNoVoice: () -> Unit,
) {
    private class Reading(val request: Int) {
        var job: Job? = null
    }

    private var active: Reading? = null

    fun toggle(request: Int, text: String, language: Language) {
        val previous = active
        cancel()
        if (previous?.request == request || !isShowing()) return
        val next = Reading(request)
        active = next
        show(request, true)
        next.job = scope.launch {
            val started = play(Pronunciation.Speech(text, language), { active === next && isShowing() }) { ended(next) }
            if (started || active !== next) return@launch
            ended(next)
            onNoVoice()
        }
    }

    fun cancel() {
        val current = active ?: return
        ended(current)
        current.job?.cancel()
        // The screen may be closing, and its scope with it: a cancelled scope would not start it otherwise.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { stop() } }
    }

    private fun ended(reading: Reading) {
        if (active !== reading) return
        active = null
        show(reading.request, false)
    }
}
