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
        val gone = listOf(
            cache.with("updates/screenlate.apk"),
            cache.with("audio/4b1f_9c2e.mp3"),
            cache.with("audio/4b1f_9c2e.meta"),
            files.with("catalog.json"),
            files.with("catalog-v2.json"),
            noBackup.with("offline-audio-catalog.json"),
            noBackup.with("audio-downloads/zh-pack.partial"),
        )
        val kept = listOf(
            files.with("dictionaries/1/index.json"),
            cache.with("staged/recording.m4a"),
            cache.with("audio/local/collection-1.opus"),
            noBackup.with("offline-audio/collections.json"),
        )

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
