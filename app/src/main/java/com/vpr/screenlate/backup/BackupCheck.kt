package com.vpr.screenlate.backup

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException

/** The backup was written, but read again it turned out damaged, incomplete or unreadable. */
class DamagedBackupException(cause: Throwable) : IOException("The written backup does not read back whole", cause)

/**
 * Writes [contents] to [openOutput] and returns once the file, read again from [openInput], proved whole: every entry
 * is unpacked and compared with its checksum, up to the end of the archive. [onProgress] is as for
 * [BackupArchive.write]. Throws [DamagedBackupException] when the check fails.
 */
internal suspend fun BackupArchive.writeChecked(
    contents: BackupArchive.Contents,
    openOutput: () -> OutputStream?,
    openInput: () -> InputStream?,
    onProgress: (Long) -> Unit = {},
) {
    (openOutput() ?: error("No output")).use { write(it, contents, onProgress) }
    try {
        val head = (openInput() ?: throw IOException("No input")).use { read(it, Unread) }
        if (head.manifest.createdAt != contents.manifest.createdAt) throw IOException("Another backup")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw DamagedBackupException(e)
    }
}

/** Takes no file: the archive unpacks what a reader leaves unread, checksums included. */
private object Unread : BackupArchive.Reader {
    override suspend fun font(name: String, input: InputStream) = Unit

    override suspend fun modelFile(id: String, path: String, input: InputStream) = Unit

    override suspend fun dictionaryFile(index: Int, path: String, input: InputStream) = Unit

    override suspend fun dictionaryDone(index: Int) = Unit
}
