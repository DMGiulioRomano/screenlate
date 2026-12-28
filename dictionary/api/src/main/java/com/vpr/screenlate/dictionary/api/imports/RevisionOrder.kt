package com.vpr.screenlate.dictionary.api.imports

/**
 * Compares upstream revision strings safely, so that an older copy never passes for a newer one.
 * Strings that share a comparable non-numeric skeleton (`"Jiten 26-12-06"` vs `"Jiten 26-12-10"`, `"2025.11.23"` vs
 * `"2026.10.22"`) or a strict numeric suffix extension (`"2026-12-06"` vs `"2026-12-06.1"`) are ordered numerically
 * segment-by-segment; otherwise [opaqueAssumedNewer] applies.
 */
internal object RevisionOrder {
    private val PART_RE = Regex("\\d+|\\D+")

    fun isNewer(installed: String, candidate: String, opaqueAssumedNewer: Boolean): Boolean {
        if (candidate.isBlank() || candidate == installed) return false
        val a = tokenize(installed)
        val b = tokenize(candidate)
        if (a.skeleton.isEmpty() || a.numbers.isEmpty() || b.numbers.isEmpty()) {
            return opaqueAssumedNewer
        }
        if (a.skeleton == b.skeleton) {
            for (i in a.numbers.indices) {
                val diff = b.numbers[i].compareTo(a.numbers[i])
                if (diff != 0) return diff > 0
            }
            return false
        }
        if (isNumericSuffixExtension(a.skeleton, b.skeleton)) {
            for (i in a.numbers.indices) {
                val diff = b.numbers[i].compareTo(a.numbers[i])
                if (diff != 0) return diff > 0
            }
            return true
        }
        if (isNumericSuffixExtension(b.skeleton, a.skeleton)) {
            for (i in b.numbers.indices) {
                val diff = b.numbers[i].compareTo(a.numbers[i])
                if (diff != 0) return diff > 0
            }
            return false
        }
        return opaqueAssumedNewer
    }

    private fun isNumericSuffixExtension(shorter: String, longer: String): Boolean {
        if (!longer.startsWith(shorter) || longer.length <= shorter.length) return false
        val suffix = longer.substring(shorter.length)
        return suffix.matches(Regex("(?:[-]#)+"))
    }

    private data class Tokens(val skeleton: String, val numbers: List<Long>)

    private fun tokenize(value: String): Tokens {
        val skeleton = StringBuilder()
        val numbers = mutableListOf<Long>()
        for (match in PART_RE.findAll(value.trim())) {
            val part = match.value
            if (part[0].isDigit()) {
                val parsed = part.toLongOrNull() ?: return Tokens("", emptyList())
                skeleton.append('#')
                numbers += parsed
            } else {
                skeleton.append(
                    part.lowercase()
                        .replace('.', '-')
                        .replace('_', '-')
                        .replace('/', '-'),
                )
            }
        }
        return Tokens(skeleton.toString(), numbers)
    }
}
