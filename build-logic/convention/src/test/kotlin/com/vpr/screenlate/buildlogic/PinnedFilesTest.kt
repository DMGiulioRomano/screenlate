package com.vpr.screenlate.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PinnedFilesTest {
    private val sha256 = "0123456789abcdef".repeat(4)

    private fun file(name: String = "a.zip", url: String = "https://example.org/1/a.zip", sha256: String = this.sha256) =
        """{"file": "$name", "entry": "a", "url": "$url", "sha256": "$sha256"}"""

    @Test
    fun `every list of the manifest gives its files`() {
        val files = pinnedFiles("""{"dictionaries": [${file("a.zip")}, ${file("b.bin")}], "models": [${file("c.zip")}]}""")

        assertEquals(listOf("a.zip", "b.bin", "c.zip"), files.map { it.name })
        assertEquals(PinnedFile("a.zip", "https://example.org/1/a.zip", sha256), files.first())
    }

    @Test
    fun `a file without a full checksum fails the build`() {
        listOf("", "0123", sha256.dropLast(1) + "g").forEach { wrong ->
            assertThrows(IllegalArgumentException::class.java) { pinnedFiles("""{"models": [${file(sha256 = wrong)}]}""") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            pinnedFiles("""{"models": [{"file": "a.zip", "url": "https://example.org/a.zip"}]}""")
        }
    }

    @Test
    fun `only plain names and encrypted addresses are read`() {
        assertThrows(IllegalArgumentException::class.java) { pinnedFiles("""{"models": [${file(name = "../a.zip")}]}""") }
        assertThrows(IllegalArgumentException::class.java) { pinnedFiles("""{"models": [${file(url = "http://example.org/a.zip")}]}""") }
    }

    @Test
    fun `two files of one name fail the build`() {
        assertThrows(IllegalArgumentException::class.java) { pinnedFiles("""{"dictionaries": [${file()}], "models": [${file()}]}""") }
    }
}
