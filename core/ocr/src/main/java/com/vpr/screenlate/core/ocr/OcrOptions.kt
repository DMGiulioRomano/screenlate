package com.vpr.screenlate.core.ocr

/** The recognizers a scan uses. */
enum class OcrEngines {
    /** Lens, with the on-device model for the draft and as the fallback. */
    BOTH,

    /** Lens only: no draft, and no result without network. */
    CLOUD,

    /** The on-device model only. */
    DEVICE,
}

/**
 * @property deferWholeImage with both engines, the on-device one reads the bands around the aim at once but the whole
 *   image only when Lens is late or fails; when Lens answers in time, that work is saved.
 */
data class OcrOptions(
    val engines: OcrEngines = OcrEngines.BOTH,
    val deferWholeImage: Boolean = false,
)
