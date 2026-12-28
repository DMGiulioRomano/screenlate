package com.vpr.screenlate.buildlogic

import groovy.json.JsonSlurper

/** A file the build downloads: its [name] among the assets and the lower case hex [sha256] of what [url] must give. */
internal data class PinnedFile(val name: String, val url: String, val sha256: String)

/**
 * The files of a [manifest]: a JSON object of lists, whose items have a `file`, a `url` and a `sha256`. An item that
 * does not pin its file fails the build.
 */
internal fun pinnedFiles(manifest: String): List<PinnedFile> {
    val lists = (JsonSlurper().parseText(manifest) as Map<*, *>).values
    val files = lists.flatMap { it as List<*> }.map { item ->
        val fields = item as Map<*, *>
        val name = fields["file"] as? String
        val url = fields["url"] as? String
        val sha256 = fields["sha256"] as? String
        require(name != null && NAME.matches(name)) { "Not a plain file name: $name" }
        require(url != null && url.startsWith("https://")) { "$name: not an https address: $url" }
        require(sha256 != null && SHA256.matches(sha256)) { "$name: not a SHA-256: $sha256" }
        PinnedFile(name, url, sha256)
    }
    val repeated = files.groupBy { it.name }.filterValues { it.size > 1 }.keys
    require(repeated.isEmpty()) { "Listed more than once: $repeated" }
    return files
}

private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
private val SHA256 = Regex("[0-9a-f]{64}")
