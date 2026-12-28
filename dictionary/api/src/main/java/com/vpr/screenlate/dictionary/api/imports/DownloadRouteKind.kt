package com.vpr.screenlate.dictionary.api.imports

/**
 * Where an earlier version downloaded a dictionary from. The app no longer downloads anything; the installed
 * dictionaries ([com.vpr.screenlate.dictionary.api.registry.DictionaryEntity.installRoute]) and backups still name it.
 */
enum class DownloadRouteKind {
    ORIGINAL,
    MIRROR,
}
