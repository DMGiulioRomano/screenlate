package com.vpr.screenlate.overlay

import com.vpr.screenlate.core.ocr.OcrEngineType

/** What the popup's OCR source badge shows and explains on tap. */
internal enum class EngineLabel(val kind: String) {
    NONE(""),

    /** Only in photos stored while the app could use Google Lens. */
    LENS("lens"),
    APP_TEXT("app_text"),
    DRAFT("draft"),
    DEVICE("device"),
}

/** The chip for text from [engine]; an on-device text is a draft until the scan's [final] one. */
internal fun engineLabelOf(engine: OcrEngineType?, final: Boolean): EngineLabel = when (engine) {
    null -> EngineLabel.NONE
    OcrEngineType.LENS -> EngineLabel.LENS
    OcrEngineType.ACCESSIBILITY -> EngineLabel.APP_TEXT
    OcrEngineType.ML_KIT, OcrEngineType.DEVICE_MODEL -> if (final) EngineLabel.DEVICE else EngineLabel.DRAFT
}

/**
 * ➕ waits while the scan still refines its text ([pending]), so a note takes the final text where it has the word. A
 * word read from the app's own text ([engine]) is exact already.
 */
internal fun noteWaitsForText(pending: Boolean, engine: OcrEngineType?): Boolean =
    pending && engine != OcrEngineType.ACCESSIBILITY
