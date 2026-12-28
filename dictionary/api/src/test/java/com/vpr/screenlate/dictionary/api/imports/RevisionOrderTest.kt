package com.vpr.screenlate.dictionary.api.imports

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RevisionOrderTest {
    @Test
    fun `revision comparison never takes an older copy for a newer one, and an opaque revision only when asked to`() {
        assertThat(RevisionOrder.isNewer("Jiten 26-12-10", "Jiten 26-12-06", opaqueAssumedNewer = false)).isFalse()
        assertThat(RevisionOrder.isNewer("Jiten 26-12-06", "Jiten 26-12-10", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("Jiten 26-12-06", "Jiten 26-12-06", opaqueAssumedNewer = true)).isFalse()
        assertThat(RevisionOrder.isNewer("2025.11.23", "2026-11-26", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("2026_12_06", "2026-12-07", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("2026-12-06", "2026-12-06.1", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("1.2", "1.2.1", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("1.2.1", "1.2", opaqueAssumedNewer = false)).isFalse()

        assertThat(RevisionOrder.isNewer("build-alpha", "release-zeta", opaqueAssumedNewer = true)).isTrue()
        assertThat(RevisionOrder.isNewer("build-alpha", "release-zeta", opaqueAssumedNewer = false)).isFalse()
    }
}
