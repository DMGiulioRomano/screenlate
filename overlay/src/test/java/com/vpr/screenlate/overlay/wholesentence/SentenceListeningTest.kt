package com.vpr.screenlate.overlay.wholesentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.audio.Pronunciation
import com.vpr.screenlate.core.common.Language
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SentenceListeningTest {
    private val spoken = mutableListOf<String>()
    private val shown = mutableListOf<Pair<Int, Boolean>>()
    private var ends = mutableListOf<() -> Unit>()
    private var stops = 0
    private var noVoice = 0
    private var showing = true
    private var prepared = CompletableDeferred(true)

    private fun TestScope.listening(scope: CoroutineScope = this) = SentenceListening(
        scope = scope,
        isShowing = { showing },
        play = { pronunciation, canStart, onEnded ->
            val started = prepared.await() && canStart()
            if (started) {
                spoken += (pronunciation as Pronunciation.Speech).text
                ends += onEnded
            }
            started
        },
        stop = {
            yield()
            stops++
        },
        show = { request, on -> shown += request to on },
        onNoVoice = { noVoice++ },
    )

    @Test
    fun `a second tap stops and a third one starts again`() = runTest {
        val listening = listening()
        repeat(3) {
            listening.toggle(1, "你好。", Language.CHINESE)
            runCurrent()
        }
        assertThat(shown).containsExactly(1 to true, 1 to false, 1 to true).inOrder()
        assertThat(spoken).containsExactly("你好。", "你好。")
        assertThat(stops).isEqualTo(1)
        // The end of the first reading, told late, does not concern the second.
        ends.first()()
        assertThat(shown).hasSize(3)
    }

    @Test
    fun `the button goes back when the sentence is over`() = runTest {
        val listening = listening()
        listening.toggle(1, "你好。", Language.CHINESE)
        runCurrent()
        ends.single()()
        assertThat(shown.last()).isEqualTo(1 to false)
        listening.cancel()
        runCurrent()
        assertThat(stops).isEqualTo(0)
        assertThat(noVoice).isEqualTo(0)
    }

    @Test
    fun `without an installed voice it says so`() = runTest {
        prepared = CompletableDeferred(false)
        listening().toggle(1, "你好。", Language.CHINESE)
        runCurrent()
        assertThat(shown).containsExactly(1 to true, 1 to false).inOrder()
        assertThat(noVoice).isEqualTo(1)
    }

    @Test
    fun `a view closed while the voice is being prepared stays silent`() = runTest {
        prepared = CompletableDeferred()
        val listening = listening()
        listening.toggle(1, "你好。", Language.CHINESE)
        runCurrent()
        listening.cancel()
        prepared.complete(true)
        runCurrent()
        assertThat(spoken).isEmpty()
        assertThat(noVoice).isEqualTo(0)
        showing = false
        listening.toggle(1, "你好。", Language.CHINESE)
        runCurrent()
        assertThat(spoken).isEmpty()
    }

    @Test
    fun `the voice stops when the screen closes, even with its scope gone already`() = runTest {
        val screen = CoroutineScope(coroutineContext + Job())
        val listening = listening(screen)
        listening.toggle(1, "你好。", Language.CHINESE)
        runCurrent()
        screen.cancel()
        listening.cancel()
        runCurrent()
        assertThat(stops).isEqualTo(1)
    }
}
