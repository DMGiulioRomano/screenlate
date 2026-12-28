package com.vpr.screenlate.overlay.web

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LookupPageResilienceTest {
    @Test
    fun requestsThatTheAppDoesNotAnswerAreRefused() {
        assertThat(LookupPage.isNetworkRequest("https")).isTrue()
        assertThat(LookupPage.isNetworkRequest("HTTP")).isTrue()
        assertThat(LookupPage.isNetworkRequest("data")).isFalse()
        assertThat(LookupPage.isNetworkRequest("blob")).isFalse()
        assertThat(LookupPage.isNetworkRequest(null)).isFalse()
    }
}
