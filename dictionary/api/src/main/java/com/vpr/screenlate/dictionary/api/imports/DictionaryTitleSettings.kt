package com.vpr.screenlate.dictionary.api.imports

/**
 * The settings outside the dictionary modules that name a dictionary by its title, which changes with a new version
 * (`CC-CEDICT [2026-12-27]`). The app binds it.
 */
interface DictionaryTitleSettings {
    /** The installed dictionary called [old] is called [new] from now on. */
    suspend fun renamed(old: String, new: String)
}
