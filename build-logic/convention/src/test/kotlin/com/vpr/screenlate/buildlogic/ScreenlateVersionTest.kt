package com.vpr.screenlate.buildlogic

import java.io.File
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScreenlateVersionTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun codeFromTagAndCommitCount() {
        assertEquals(
            ScreenlateVersion("1.2.0", 102001600, 1600, "abc1234"),
            ScreenlateVersion.parse("v1.2.0\n", "abc1234\n", "1600\n"),
        )
        assertEquals(ScreenlateVersion("0.12.0", 12000001, 1, null), ScreenlateVersion.parse("0.12.0", "", "1"))
    }

    @Test
    fun defaultWithoutTagOrCount() {
        assertEquals(ScreenlateVersion("0.1.0", 1000000, 0, null), ScreenlateVersion.parse(null, null, null))
        assertEquals(ScreenlateVersion("0.1.0", 1000000, 0, null), ScreenlateVersion.parse("nightly", null, "many"))
    }

    @Test
    fun partsAbove99AreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ScreenlateVersion.parse("v1.100.0", null, null) }
    }

    @Test
    fun codeStaysWithinAndroidsLimit() {
        assertEquals(2_099_999_999, ScreenlateVersion.parse("v20.99.99", null, "9999").code)
        assertEquals(2_100_000_000, ScreenlateVersion.parse("v21.0.0", null, "0").code)
        assertThrows(IllegalArgumentException::class.java) { ScreenlateVersion.parse("v21.0.0", null, "1") }
        // Would wrap around to a valid Int.
        assertThrows(IllegalArgumentException::class.java) { ScreenlateVersion.parse("v43.0.0", null, "1") }
    }

    @Test
    fun codeIsAboveEveryBuildMadeBeforeCommitsCounted() {
        assertTrue(ScreenlateVersion.parse("v1.2.0", null, null).code > 10200)
    }

    @Test
    fun versionFileOfASourceArchive() {
        assertEquals(ScreenlateVersion("1.2.0", 102001600, 1600, null), ScreenlateVersion.fromFile("1.2.0 1600\n"))
        // Archives made before the count was written.
        assertEquals(ScreenlateVersion("1.2.0", 102000000, 0, null), ScreenlateVersion.fromFile("1.2.0\n"))
    }

    @Test
    fun sourceArchiveWithoutGitTakesTheVersionFromItsFile() {
        File(folder.root, "version.txt").writeText("1.2.0 1600\n")
        assertEquals(ScreenlateVersion("1.2.0", 102001600, 1600, null), versionOfFolder())
    }

    @Test
    fun aMergeOnMainIsAboveTheMergedBranch() {
        git("init", "-q", "-b", "main")
        commit("first")
        git("tag", "v1.2.0")
        val start = versionOfFolder()
        assertEquals("1.2.0", start.name)
        assertEquals(102000001, start.code)

        git("checkout", "-q", "-b", "feat/one")
        repeat(3) { commit("one $it") }
        val branch = versionOfFolder()

        git("checkout", "-q", "main")
        commit("meanwhile on main")
        git("merge", "-q", "--no-ff", "-m", "merge", "feat/one")
        val merged = versionOfFolder()

        assertEquals(102000004, branch.code)
        assertEquals(102000006, merged.code)
        assertTrue(git("rev-parse", "HEAD").startsWith(merged.commit!!))
    }

    private fun versionOfFolder() = ProjectBuilder.builder().withProjectDir(folder.root).build().screenlateVersion()

    private fun commit(message: String) = git("commit", "-q", "--allow-empty", "-m", message)

    private fun git(vararg args: String): String {
        val identity = listOf("-c", "user.name=Test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false")
        val process = ProcessBuilder(listOf("git") + identity + args).directory(folder.root).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
        return output
    }
}
