package com.vpr.screenlate.core.anki

import androidx.annotation.StringRes
import com.vpr.screenlate.core.anki.audio.AudioSourceType

/** Display names shared by the app screens and the popup. */
@get:StringRes
val AudioSourceType.label: Int
    get() = when (this) {
        AudioSourceType.TEXT_TO_SPEECH -> R.string.audio_source_tts
        AudioSourceType.OFFLINE_COLLECTION -> R.string.audio_source_offline_collection
    }

@get:StringRes
val AnkiProblem.message: Int
    get() = when (this) {
        AnkiProblem.NOT_INSTALLED -> R.string.anki_problem_not_installed
        AnkiProblem.NO_PERMISSION -> R.string.anki_problem_no_permission
        AnkiProblem.MODEL_MISSING -> R.string.anki_problem_model_missing
        AnkiProblem.DECK_MISSING -> R.string.anki_problem_deck_missing
        AnkiProblem.FIELDS_CHANGED -> R.string.anki_problem_fields_changed
    }
