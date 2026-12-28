package com.vpr.screenlate.buildlogic

import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

/**
 * Generates the asset with how Chinese characters are composed: downloads the pinned makemeahanzi dictionary, which is
 * not in the repository, and runs [script] on it. The download is kept in [cacheDir] for later builds.
 */
abstract class CharacterCompositionsTask @Inject constructor(private val operations: ExecOperations) : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    /** SHA-256 of the file at [url], in lower case hex; another file fails the build. */
    @get:Input
    abstract val sha256: Property<String>

    /** Python 3 script that takes the downloaded file and the file to write. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val script: RegularFileProperty

    /** Path of the result inside the assets root. */
    @get:Input
    abstract val assetName: Property<String>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val source = DownloadCache(cacheDir.get().asFile).get("makemeahanzi-dictionary.txt", url.get(), sha256.get()) {
            logger.lifecycle("Downloading ${url.get()}")
        }
        val target = outputDir.get().asFile.resolve(assetName.get())
        operations.exec { commandLine("python3", script.get().asFile.path, source.path, target.path) }
    }
}
