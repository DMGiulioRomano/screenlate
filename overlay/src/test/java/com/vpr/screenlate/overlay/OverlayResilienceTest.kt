package com.vpr.screenlate.overlay

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.photos.LookupSources
import com.vpr.screenlate.overlay.source.SourceChange
import com.vpr.screenlate.overlay.source.recognition
import com.vpr.screenlate.overlay.source.sourceChange
import com.vpr.screenlate.overlay.source.viewport
import com.vpr.screenlate.overlay.ui.dispatchSelectionAction
import org.junit.Test

class OverlayResilienceTest {

    @Test
    fun `text selection share action dismisses overlay before invoking onShare`() {
        val events = mutableListOf<String>()
        dispatchSelectionAction(
            text = "hello",
            dismiss = { events += "dismiss" },
            action = { events += "share:$it" },
        )
        assertThat(events).containsExactly("dismiss", "share:hello").inOrder()

        events.clear()
        dispatchSelectionAction(
            text = "",
            dismiss = { events += "dismiss" },
            action = { events += "share:$it" },
        )
        assertThat(events).isEmpty()
    }

    @Test
    fun `reconciling photo to screen transition after deferred capture yields DOCK`() {
        val sources = LookupSources()
        val camera = sources.present()
        camera.showPhoto(1, 1, recognition(Language.JAPANESE), viewport())
        val photo = sources.source.value
        camera.close()
        val screen = sources.source.value

        assertThat(sourceChange(photo, screen)).isEqualTo(SourceChange.DOCK)
    }
}
