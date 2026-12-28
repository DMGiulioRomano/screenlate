package com.vpr.screenlate.settings

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemovedNetworkFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val files by lazy { folder.newFolder("files") }
    private val noBackup by lazy { folder.newFolder("no_backup") }
    private val cache by lazy { folder.newFolder("cache") }

    private fun File.with(path: String) = File(this, path).apply {
        parentFile?.mkdirs()
        writeText("content")
    }

    @Test
    fun `an upgrade loses what was downloaded and nothing else`() {
        val gone = listOf(cache.with("updates/screenlate.apk"))
        val kept = listOf(files.with("dictionaries/1/index.json"), cache.with("staged/recording.m4a"))

        RemovedNetworkFiles.clear(files, noBackup, cache)

        gone.forEach { assertThat(it.exists()).isFalse() }
        kept.forEach { assertThat(it.exists()).isTrue() }
    }

    @Test
    fun `an install without any of it is left alone`() {
        val kept = files.with("model.mnn")
        RemovedNetworkFiles.clear(files, noBackup, cache)
        assertThat(kept.exists()).isTrue()
    }
}
