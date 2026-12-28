package com.vpr.screenlate.dictionary.api.imports

import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity

/**
 * The one of [copies], the installed copies of a dictionary the app carries, that the user may switch to the carried
 * version ([shipped]): the first one, while every copy is older. A revision that cannot be compared does not count as
 * older, so a copy the user prefers is never offered for replacement by mistake.
 */
fun olderThanShipped(copies: List<DictionaryEntity>, shipped: BundledDictionaries.Copy?): DictionaryEntity? {
    if (shipped == null) return null
    return copies.takeIf { list -> list.all { RevisionOrder.isNewer(it.revision, shipped.revision, opaqueAssumedNewer = false) } }
        ?.minByOrNull { it.priority }
}
