package com.vpr.screenlate.buildlogic

import org.gradle.api.Project

/**
 * The app version. The name is the X.Y.Z of the latest `vX.Y.Z` tag, 0.1.0 without a tag. The code is
 * (X·10000 + Y·100 + Z)·10000 + [commits], the number of commits up to the checked-out one, so that every merge on main
 * makes a build that Android accepts as an update. That holds for merge commits, whose count includes the merged branch;
 * a squashed branch can count less than its own builds did. [commit] is the short hash of the checked-out commit.
 *
 * The count needs the whole history: a shallow clone counts too few commits.
 */
data class ScreenlateVersion(val name: String, val code: Int, val commits: Int, val commit: String?) {
    companion object {
        /** The highest version code that Android's stores and tools accept. */
        private const val MAX_CODE = 2_100_000_000L

        private val TAG = Regex("""v?(\d+)\.(\d+)\.(\d+)""")

        fun parse(tag: String?, commit: String?, commits: String?): ScreenlateVersion {
            val parts = tag?.trim()?.let(TAG::matchEntire)?.destructured?.toList()?.map(String::toInt)
            val (major, minor, patch) = parts ?: listOf(0, 1, 0)
            require(minor < 100 && patch < 100) { "Minor and patch versions must stay below 100: $tag" }
            val count = commits?.trim()?.toIntOrNull() ?: 0
            val code = (major * 10000L + minor * 100 + patch) * 10000 + count
            require(code <= MAX_CODE) { "The version code $code of $tag with $count commits is above Android's limit" }
            return ScreenlateVersion("$major.$minor.$patch", code.toInt(), count, commit?.trim()?.ifEmpty { null })
        }

        /** The `version.txt` of a source archive: the version and, after a space, the number of commits. */
        fun fromFile(text: String): ScreenlateVersion {
            val fields = text.trim().split(' ')
            return parse(fields[0], commit = null, commits = fields.getOrNull(1))
        }
    }
}

/**
 * Reads the version from git; a source archive without git history carries it in `version.txt` instead.
 */
fun Project.screenlateVersion(): ScreenlateVersion {
    val file = providers.fileContents(rootProject.layout.projectDirectory.file("version.txt")).asText.orNull
    if (file != null) return ScreenlateVersion.fromFile(file)
    fun git(vararg args: String): String? = runCatching {
        providers.exec {
            commandLine("git", *args)
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim().ifEmpty { null }
    }.getOrNull()
    return ScreenlateVersion.parse(
        // Only vX.Y.Z tags: a tag such as v0.2.0-rc1 would not parse and give the default version.
        tag = git("describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*", "--exclude", "v*[!0-9.]*"),
        commit = git("rev-parse", "--short", "HEAD"),
        commits = git("rev-list", "--count", "HEAD"),
    )
}
