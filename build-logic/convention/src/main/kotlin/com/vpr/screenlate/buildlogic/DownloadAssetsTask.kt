package com.vpr.screenlate.buildlogic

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
import java.io.File

/**
 * Downloads the files pinned in [manifest] into a generated assets directory; one with another SHA-256 fails the
 * build. Downloads are kept in [cacheDir] so a clean build does not fetch them again; a changed URL or checksum is
 * downloaded again, and deleting the cache forces a new download.
 */
abstract class DownloadAssetsTask : DefaultTask() {
    /** The files with their addresses and checksums; see [pinnedFiles]. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    /** Subdirectory of the assets root that receives the files. */
    @get:Input
    abstract val assetPath: Property<String>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun download() {
        val target = outputDir.get().asFile.resolve(assetPath.get())
        target.deleteRecursively()
        target.mkdirs()
        val cache = DownloadCache(cacheDir.get().asFile)
        for ((name, url, sha256) in pinnedFiles(manifest.get().asFile.readText())) {
            val cached = cache.get(name, url, sha256) { logger.lifecycle("Downloading $name from $url") }
            cached.copyTo(File(target, name), overwrite = true)
        }
    }
}
