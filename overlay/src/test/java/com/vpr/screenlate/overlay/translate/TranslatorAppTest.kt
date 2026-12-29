package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TranslatorAppTest {

    private val author = "author".toByteArray()
    private val other = "other".toByteArray()

    /** `printf author | sha256sum` */
    private val known = "636485868971eac5aca33c4a0e1800a8a11d980bcf0e3776b31002e2c5db91b2"

    @Test
    fun `only an app signed by its author alone is trusted`() {
        fun state(vararg certificates: ByteArray) = TranslatorApp.stateOf(certificates.toList(), known)

        assertThat(state(author)).isEqualTo(TranslatorAppState.TRUSTED)
        assertThat(state(other)).isEqualTo(TranslatorAppState.UNTRUSTED)
        assertThat(state()).isEqualTo(TranslatorAppState.UNTRUSTED)
        assertThat(state(author, other)).isEqualTo(TranslatorAppState.UNTRUSTED)
        assertThat(state(other, author)).isEqualTo(TranslatorAppState.UNTRUSTED)
    }

    @Test
    fun `the known certificate is the one F-Droid accepts`() {
        assertThat(TranslatorApp.stateOf(listOf(author))).isEqualTo(TranslatorAppState.UNTRUSTED)
        assertThat(TranslatorApp.CERTIFICATE)
            .isEqualTo("2b3806e745d809018a51be58d0635ffc74cc9733439407ab1ed0424a4db3e1fb")
        assertThat(TranslatorApp.PACKAGE).isEqualTo("dev.davidv.translator")
    }
}
