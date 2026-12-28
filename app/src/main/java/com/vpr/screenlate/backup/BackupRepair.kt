package com.vpr.screenlate.backup

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipException

/**
 * Until December 2026 a backup changed its compression level before the first model or dictionary file, and Android 11
 * then lost the start of that file's packed data (see [BackupArchive.write]). Everything else in such a backup is
 * whole, so it can be read around that one entry.
 */

/**
 * Has [read] read the backup that [open] opens. When its data turns out damaged, [read] gets it once more with an
 * empty file in place of the first model or dictionary file, whose entry name it is then given. Damage anywhere else
 * fails the second time as well.
 */
internal suspend fun <T> readAroundDamage(open: () -> InputStream, read: suspend (input: InputStream, damaged: String?) -> T): T = try {
    open().use { read(it, null) }
} catch (e: ZipException) {
    val first = open().use(::firstFile) ?: throw e
    Log.w("BackupRepair", "Reading the backup again without ${first.name}", e.redacted())
    open().use { read(WithEmptyFile(it, first), first.name) }
}

/** The archive's entry [name], from its local header at [start] up to [end], where the next one starts. */
internal class ArchiveEntry(val name: String, val start: Long, val end: Long)

/** The first model or dictionary file of the backup in [input], as its list of entries has it; null without one. */
internal fun firstFile(input: InputStream): ArchiveEntry? {
    val (tail, length) = tailOf(input)
    val bytes = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
    fun short(at: Int): Int = bytes.getShort(at).toInt() and 0xffff
    fun int(at: Int): Long = bytes.getInt(at).toLong() and 0xffffffffL
    // The app writes no archive comment, so the end record is the last thing in the file.
    val endRecord = tail.size - END_RECORD_SIZE
    if (endRecord < 0 || int(endRecord) != END_RECORD) return null
    val listSize = int(endRecord + 12)
    val listStart = int(endRecord + 16)
    if (listSize > endRecord || listStart + listSize + END_RECORD_SIZE != length) return null
    var at = endRecord - listSize.toInt()
    while (at + LIST_ENTRY_SIZE <= endRecord && int(at) == LIST_ENTRY) {
        val nameEnd = at + LIST_ENTRY_SIZE + short(at + 28)
        if (nameEnd > endRecord) return null
        val name = tail.decodeToString(at + LIST_ENTRY_SIZE, nameEnd)
        val start = int(at + 42)
        at = nameEnd + short(at + 30) + short(at + 32)
        if (BackupLayout.modelFile(name) != null || BackupLayout.dictionaryFile(name) != null) {
            val end = if (at + LIST_ENTRY_SIZE <= endRecord) int(at + 42) else listStart
            return if (start < end && end <= listStart) ArchiveEntry(name, start, end) else null
        }
    }
    return null
}

/** The last bytes of [input], at least [TAIL_BLOCK] of them unless it is shorter, and its whole length. */
private fun tailOf(input: InputStream): Pair<ByteArray, Long> {
    var before = ByteArray(0)
    var length = 0L
    while (true) {
        val block = ByteArray(TAIL_BLOCK)
        var filled = 0
        while (filled < block.size) {
            val read = input.read(block, filled, block.size - filled)
            if (read < 0) return before + block.copyOf(filled) to length + filled
            filled += read
        }
        length += filled
        before = block
    }
}

/** The archive in [input] with an empty file in place of [entry]. */
private class WithEmptyFile(input: InputStream, private val entry: ArchiveEntry) : FilterInputStream(input) {
    private var position = 0L
    private val empty = ByteArrayInputStream(emptyFile(entry.name))

    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position == entry.start) {
            val read = empty.read(buffer, offset, length)
            if (read > 0) return read
            skipEntry()
        }
        val wanted = if (position < entry.start) minOf(length.toLong(), entry.start - position).toInt() else length
        return super.read(buffer, offset, wanted).also { if (it > 0) position += it }
    }

    /** Skipped bytes would not be counted; every reader of a stream can do without. */
    override fun skip(count: Long): Long = 0

    override fun available(): Int = 0

    override fun markSupported(): Boolean = false

    private fun skipEntry() {
        while (position < entry.end) {
            val skipped = super.skip(entry.end - position)
            if (skipped > 0) {
                position += skipped
            } else {
                if (super.read() < 0) throw EOFException()
                position++
            }
        }
    }
}

/** The local header of a stored file of no bytes called [name], which is all such an entry has. */
private fun emptyFile(name: String): ByteArray {
    val bytes = name.toByteArray()
    return ByteBuffer.allocate(LOCAL_HEADER_SIZE + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(LOCAL_HEADER)
        .putShort(20) // The version needed to extract it, 2.0.
        .putShort(0x800) // The name is UTF-8.
        .putShort(0) // Stored.
        .putShort(0).putShort(0x21) // 1980-01-01.
        .putInt(0).putInt(0).putInt(0) // Checksum and sizes.
        .putShort(bytes.size.toShort()).putShort(0)
        .put(bytes)
        .array()
}

/** The list of entries takes about 100 bytes per file, so this holds thousands of them. */
internal const val TAIL_BLOCK = 1 shl 19

private const val LOCAL_HEADER = 0x04034b50
private const val LOCAL_HEADER_SIZE = 30
private const val LIST_ENTRY = 0x02014b50L
private const val LIST_ENTRY_SIZE = 46
private const val END_RECORD = 0x06054b50L
private const val END_RECORD_SIZE = 22
