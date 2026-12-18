package com.cqflash.app

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Extracts the original Windows 7 BIOS boot payload from an ISO9660 image.
 * The BCD and boot.wim are copied from the source ISO; no synthetic boot files
 * are generated. This is a staging step, not a complete USB installer writer.
 */
object Windows7BootFiles {
    private const val SECTOR = 2048L
    private data class Record(val name: String, val extent: Long, val size: Long, val directory: Boolean)

    fun extract(resolver: ContentResolver, uri: Uri, destination: File): List<File> {
        val temp = File.createTempFile("cqflash-win7-", ".iso", destination.parentFile ?: destination)
        try {
            resolver.openInputStream(uri)?.use { input ->
                temp.outputStream().buffered().use { output -> input.copyTo(output) }
            } ?: error("Cannot open the selected ISO.")
            RandomAccessFile(temp, "r").use { iso ->
                val pvd = ByteArray(SECTOR.toInt())
                iso.seek(16L * SECTOR)
                iso.readFully(pvd)
                check(String(pvd, 1, 5, Charsets.US_ASCII) == "CD001" && (pvd[0].toInt() and 255) == 1) {
                    "This image does not contain an ISO9660 primary volume descriptor."
                }
                val root = parseRecord(pvd, 156) ?: error("ISO root directory record is missing.")
                val wanted = setOf("BOOTMGR", "BOOT/BCD", "BOOT/BOOT.SDI", "SOURCES/BOOT.WIM")
                val found = linkedMapOf<String, Record>()
                val visited = hashSetOf<Long>()

                fun walk(dir: Record, prefix: String, depth: Int) {
                    require(depth <= 8) { "ISO directory nesting is unexpectedly deep." }
                    if (!visited.add(dir.extent)) return
                    var position = dir.extent * SECTOR
                    val end = position + dir.size
                    val block = ByteArray(SECTOR.toInt())
                    while (position < end) {
                        iso.seek(position)
                        val within = (position % SECTOR).toInt()
                        val remainingInSector = SECTOR.toInt() - within
                        val recordLength = iso.read()
                        if (recordLength < 0) break
                        if (recordLength == 0) {
                            position += remainingInSector
                            continue
                        }
                        val bytes = ByteArray(recordLength)
                        bytes[0] = recordLength.toByte()
                        iso.readFully(bytes, 1, recordLength - 1)
                        val record = parseRecord(bytes, 0)
                        if (record != null && record.name != "." && record.name != "..") {
                            val clean = record.name.substringBefore(';').uppercase(Locale.US)
                            val path = if (prefix.isEmpty()) clean else "$prefix/$clean"
                            if (record.directory) walk(record, path, depth + 1)
                            else if (path in wanted) found[path] = record
                        }
                        position += recordLength
                    }
                }
                walk(root, "", 0)
                val missing = wanted - found.keys
                check(missing.isEmpty()) {
                    "Windows 7 boot files missing from ISO: " + missing.joinToString()
                }
                destination.mkdirs()
                val outputs = mutableListOf<File>()
                for (path in wanted) {
                    val record = found.getValue(path)
                    val output = File(destination, path.lowercase(Locale.US))
                    output.parentFile?.mkdirs()
                    iso.seek(record.extent * SECTOR)
                    output.outputStream().buffered().use { out ->
                        val buffer = ByteArray(1024 * 1024)
                        var remaining = record.size
                        while (remaining > 0) {
                            val count = minOf(buffer.size.toLong(), remaining).toInt()
                            iso.readFully(buffer, 0, count)
                            out.write(buffer, 0, count)
                            remaining -= count
                        }
                    }
                    outputs.add(output)
                }
                return outputs
            }
        } finally {
            temp.delete()
        }
    }

    private fun parseRecord(bytes: ByteArray, offset: Int): Record? {
        if (offset >= bytes.size) return null
        val length = bytes[offset].toInt() and 255
        if (length < 34 || offset + length > bytes.size) return null
        val nameLength = bytes[offset + 32].toInt() and 255
        if (nameLength == 0 || offset + 33 + nameLength > bytes.size) return null
        val nameBytes = bytes.copyOfRange(offset + 33, offset + 33 + nameLength)
        val name = when {
            nameLength == 1 && nameBytes[0].toInt() == 0 -> "."
            nameLength == 1 && nameBytes[0].toInt() == 1 -> ".."
            else -> String(nameBytes, Charsets.US_ASCII)
        }
        val extent = le32(bytes, offset + 2)
        val size = le32(bytes, offset + 10)
        val flags = bytes[offset + 25].toInt() and 255
        return Record(name, extent, size, (flags and 2) != 0)
    }

    private fun le32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 255) or
            ((bytes[offset + 1].toLong() and 255) shl 8) or
            ((bytes[offset + 2].toLong() and 255) shl 16) or
            ((bytes[offset + 3].toLong() and 255) shl 24)
}
