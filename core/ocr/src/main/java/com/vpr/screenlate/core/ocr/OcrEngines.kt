package com.vpr.screenlate.core.ocr

/**
 * The recognizers a photo was read with. The app reads only on the device: the other names are of photos stored while it
 * could also use Google Lens, which still open.
 */
enum class OcrEngines {
    /** Lens, with the on-device model when Lens failed. */
    BOTH,

    /** Lens only. */
    CLOUD,

    /** The on-device model only. */
    DEVICE,
}
