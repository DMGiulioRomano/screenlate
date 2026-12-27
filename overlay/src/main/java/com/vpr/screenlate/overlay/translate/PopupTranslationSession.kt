package com.vpr.screenlate.overlay.translate

/**
 * The translations one popup session has shown, so Anki notes made from it take them instead of translating again.
 *
 * Dismissing the popup or starting a new scan clears them.
 */
class PopupTranslationSession {
    private val translations = mutableMapOf<String, String>()

    /** Records the visible [translation] of [sentence]. */
    fun setTranslation(sentence: String, translation: String) {
        translations[sentence] = translation
    }

    /** Returns the visible translation recorded for [sentence], if any. */
    fun getTranslation(sentence: String): String? = translations[sentence]

    fun clear() {
        translations.clear()
    }
}
