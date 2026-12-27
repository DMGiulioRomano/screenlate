package com.vpr.screenlate.overlay

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ocr.OcrEngineType
import org.junit.Test

class OcrStatusTest {
    @Test
    fun `other engines name themselves`() {
        assertThat(engineLabelOf(OcrEngineType.ACCESSIBILITY, final = false)).isEqualTo(EngineLabel.APP_TEXT)
        assertThat(engineLabelOf(null, final = true)).isEqualTo(EngineLabel.NONE)
    }

    @Test
    fun `a device result before the final one is a draft`() {
        assertThat(engineLabelOf(OcrEngineType.DEVICE_MODEL, final = false)).isEqualTo(EngineLabel.DRAFT)
        assertThat(engineLabelOf(OcrEngineType.DEVICE_MODEL, final = true)).isEqualTo(EngineLabel.DEVICE)
    }

    @Test
    fun `an old photo keeps the label of what read it`() {
        assertThat(engineLabelOf(OcrEngineType.LENS, final = true)).isEqualTo(EngineLabel.LENS)
        assertThat(engineLabelOf(OcrEngineType.ML_KIT, final = true)).isEqualTo(EngineLabel.DEVICE)
    }

    @Test
    fun `a note waits for the final text of a recognized word`() {
        assertThat(noteWaitsForText(pending = true, OcrEngineType.DEVICE_MODEL)).isTrue()
        assertThat(noteWaitsForText(pending = true, null)).isTrue()
        assertThat(noteWaitsForText(pending = false, OcrEngineType.DEVICE_MODEL)).isFalse()
        assertThat(noteWaitsForText(pending = false, OcrEngineType.LENS)).isFalse()
    }

    @Test
    fun `a word from the app's own text needs no wait`() {
        assertThat(noteWaitsForText(pending = true, OcrEngineType.ACCESSIBILITY)).isFalse()
    }
}
