package com.cqflash.app

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

data class Windows7IsoEntry(
    val path: String,
    val isDirectory: Boolean,
    val sourceOffset: Long,
    val size: Long
)

data class PreparedWindows7Iso(
    val file: File,
    val entries: List<Windows7IsoEntry>,
    val totalFileBytes: Long,
    private val deleteWhenFinished: Boolean
) {
    fun cleanup() {
        if (deleteWhenFinished) file.delete()
    }
}

/**
 * Reads the ISO9660/Joliet file tree from a Windows 7 installation ISO.
 * File data is left in the original/staged ISO and streamed to the card later.
 */
object Windows7InstallerImage {
    private const val SECTOR = 2048L
    private const val MAX_IMAGE_BYTES = 64L * 1024L * 1024L * 1024L

    private data class Volume(val rootExtent: Long, val rootSize: Long, val charset: java.nio.charset.Charset)
    private data class Record(
        val name: String,
        val extent: Long,
        val size: Long,
        val isDirectory: Boolean,
        val multiExtent: Boolean
    )

    fun prepare(
        resolver: ContentResolver,
        uri: Uri,
        cacheDirectory: File,
        expectedSize: Long,
        onCopyProgress: (Long, Long) -> Unit
    ): PreparedWindows7Iso {
        val existing = if (uri.scheme == "file") uri.path?.let(::File) else null
        val local = existing?.takeIf { it.isFile && it.canRead() }
        val staged: File
        val deleteWhenFinished: Boolean
        if (local != null) {
            staged = local
            deleteWhenFinished = false
            onCopyProgress(local.length(), local.length())
        } else {
            cacheDirectory.mkdirs()
            staged = File.createTempFile("cqflash-win7-source-", ".iso", cacheDirectory)
            deleteWhenFinished = true
            try {
                resolver.openInputStream(uri)?.use { input ->
                    staged.outputStream().buffered(1024 * 1024).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        var copied = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            copied += count.toLong()
                            require(copied <= MAX_IMAGE_BYTES) { "Windows 7 ISO is larger than CQFLASH's 64 GiB staging limit." }
                            output.write(buffer, 0, count)
                            onCopyProgress(copied, if (expectedSize > 0L) expectedSize else -1L)
                        }
                    }
                } ?: error("Could not open the selected ISO.")
            } catch (failure: Exception) {
                staged.delete()
                throw failure
            }
        }

        try {
            require(staged.length() > 0L) { "The selected Windows 7 ISO is empty." }
            require(staged.length() <= MAX_IMAGE_BYTES) { "Windows 7 ISO is larger than CQFLASH's 64 GiB limit." }
            val required = setOf("BOOTMGR", "BOOT/BCD", "BOOT/BOOT.SDI", "SOURCES/BOOT.WIM")
            val candidates = listOfNotNull(
                runCatching { scan(staged, true) }.getOrNull(),
                runCatching { scan(staged, false) }.getOrNull()
            ).distinctBy { entries -> entries.joinToString("|") { it.path + ":" + it.sourceOffset + ":" + it.size } }
            check(candidates.isNotEmpty()) {
                "CQFLASH could not read either the ISO9660 or Joliet directory listing."
            }
            fun candidatePaths(entries: List<Windows7IsoEntry>) =
                entries.filterNot { it.isDirectory }
                    .map { it.path.replace('\\', '/').uppercase(Locale.US) }.toSet()
            val entries = candidates.firstOrNull { candidate ->
                val paths = candidatePaths(candidate)
                required.all { it in paths } &&
                    ("SOURCES/INSTALL.WIM" in paths || "SOURCES/INSTALL.SWM" in paths)
            } ?: candidates.maxByOrNull { candidate ->
                val paths = candidatePaths(candidate)
                required.count { it in paths } +
                    if ("SOURCES/INSTALL.WIM" in paths || "SOURCES/INSTALL.SWM" in paths) 1 else 0
            }!!
            val paths = candidatePaths(entries)
            val missing = required - paths
            val visibleEntries = entries
                .filter { it.path.count { character -> character == '/' } <= 1 }
                .map { it.path }
                .distinct()
                .take(50)
                .joinToString(", ")
                .ifEmpty { "(none)" }
            check(missing.isEmpty()) {
                "Windows 7 boot files were not found in either ISO9660 or Joliet directory listing: " +
                    missing.joinToString() + ". CQFLASH could see: " + visibleEntries +
                    ". The source ISO has not been changed."
            }
            check("SOURCES/INSTALL.WIM" in paths || "SOURCES/INSTALL.SWM" in paths) {
                "Windows setup image was not found in either ISO9660 or Joliet listing (expected SOURCES/INSTALL.WIM or INSTALL.SWM)."
            }
            val total = entries.filterNot { it.isDirectory }.sumOf { it.size }
            return PreparedWindows7Iso(staged, entries, total, deleteWhenFinished)
        } catch (failure: Exception) {
            if (deleteWhenFinished) staged.delete()
            throw failure
        }
    }

    private fun scan(file: File, preferJoliet: Boolean): List<Windows7IsoEntry> {
        RandomAccessFile(file, "r").use { iso ->
            val volume = readVolume(iso, file.length(), preferJoliet)
            val result = ArrayList<Windows7IsoEntry>()
            val paths = HashSet<String>()
            val visited = HashSet<String>()

            fun walk(extent: Long, size: Long, prefix: String, depth: Int) {
                require(depth <= 32) { "ISO folder nesting is too deep." }
                val visitKey = extent.toString() + ":" + size.toString()
                if (!visited.add(visitKey)) return
                require(size >= 0L && extent >= 0L && extent * SECTOR + size <= file.length()) {
                    "ISO contains a directory outside the image."
                }
                var cursor = 0L
                while (cursor < size) {
                    val withinSector = cursor % SECTOR
                    val remainingInSector = SECTOR - withinSector
                    iso.seek(extent * SECTOR + cursor)
                    val recordLength = iso.read()
                    if (recordLength < 0) break
                    if (recordLength == 0) {
                        cursor += remainingInSector
                        continue
                    }
                    require(recordLength >= 34 && recordLength.toLong() <= remainingInSector && cursor + recordLength <= size) {
                        "ISO contains a malformed directory record."
                    }
                    val bytes = ByteArray(recordLength)
                    bytes[0] = recordLength.toByte()
                    iso.readFully(bytes, 1, recordLength - 1)
                    val record = parseRecord(bytes, volume.charset)
                    cursor += recordLength
                    if (record == null || record.name == "." || record.name == "..") continue
                    check(!record.multiExtent) {
                        "This ISO uses a multi-extent file that CQFLASH cannot safely copy yet: " + record.name
                    }
                    val component = cleanComponent(record.name)
                    val path = if (prefix.isEmpty()) component else prefix + "/" + component
                    require(path.length <= 240) { "ISO path is too long for a safe Windows setup USB: " + path }
                    val normalized = path.uppercase(Locale.US)
                    if (record.isDirectory) {
                        if (paths.add(normalized)) {
                            result.add(Windows7IsoEntry(path, true, record.extent * SECTOR, record.size))
                        }
                        walk(record.extent, record.size, path, depth + 1)
                    } else {
                        require(record.size <= 0xFFFFFFFFL) {
                            "FAT32 cannot store this file (over 4 GiB): " + path
                        }
                        require(record.extent * SECTOR + record.size <= file.length()) {
                            "ISO file data is outside the image: " + path
                        }
                        check(paths.add(normalized)) { "ISO contains duplicate Windows paths: " + path }
                        result.add(Windows7IsoEntry(path, false, record.extent * SECTOR, record.size))
                    }
                    check(result.size <= 50000) { "ISO contains too many files/folders for safe preparation." }
                }
            }

            walk(volume.rootExtent, volume.rootSize, "", 0)
            check(result.any { !it.isDirectory }) { "No files were found in the ISO9660 directory tree." }
            return result
        }
    }

    private fun readVolume(iso: RandomAccessFile, fileSize: Long, preferJoliet: Boolean): Volume {
        var primary: ByteArray? = null
        var joliet: ByteArray? = null
        val block = ByteArray(SECTOR.toInt())
        for (sector in 16L..63L) {
            val position = sector * SECTOR
            if (position + SECTOR > fileSize) break
            iso.seek(position)
            iso.readFully(block)
            if (String(block, 1, 5, Charsets.US_ASCII) != "CD001" || block[6].toInt() != 1) continue
            when (block[0].toInt() and 0xff) {
                1 -> if (primary == null) primary = block.copyOf()
                2 -> {
                    val escape = block.copyOfRange(88, 91)
                    if (escape[0] == '%'.code.toByte() && escape[1] == '/'.code.toByte() &&
                        escape[2].toInt() in intArrayOf('@'.code, 'C'.code, 'E'.code)
                    ) joliet = block.copyOf()
                }
                255 -> break
            }
        }
        val descriptor = (if (preferJoliet) joliet ?: primary else primary ?: joliet)
            ?: error("No ISO9660 primary or Joliet volume descriptor was found.")
        val useJoliet = descriptor[0].toInt() == 2
        val charset = if (useJoliet) Charsets.UTF_16BE else Charsets.US_ASCII
        val root = parseRecord(descriptor.copyOfRange(156, descriptor.size), charset)
            ?: error("ISO root directory record is missing.")
        check(root.isDirectory) { "ISO root record is not a directory." }
        check(root.extent * SECTOR + root.size <= fileSize) { "ISO root directory points outside the image." }
        return Volume(root.extent, root.size, charset)
    }

    private fun parseRecord(bytes: ByteArray, charset: java.nio.charset.Charset): Record? {
        if (bytes.isEmpty()) return null
        val length = bytes[0].toInt() and 0xff
        if (length < 34 || length > bytes.size) return null
        val nameLength = bytes[32].toInt() and 0xff
        if (nameLength == 0 || 33 + nameLength > length) return null
        val nameBytes = bytes.copyOfRange(33, 33 + nameLength)
        val name = when {
            (nameLength == 1 && nameBytes[0].toInt() == 0) ||
                (nameLength == 2 && nameBytes[0].toInt() == 0 && nameBytes[1].toInt() == 0) -> "."
            (nameLength == 1 && nameBytes[0].toInt() == 1) ||
                (nameLength == 2 && nameBytes[0].toInt() == 0 && nameBytes[1].toInt() == 1) -> ".."
            else -> String(nameBytes, charset).replace(Regex(";[0-9]+$"), "").removeSuffix(".")
        }
        return Record(
            name,
            le32(bytes, 2),
            le32(bytes, 10),
            (bytes[25].toInt() and 0x02) != 0,
            (bytes[25].toInt() and 0x80) != 0
        )
    }

    private fun cleanComponent(value: String): String {
        require(value.isNotBlank() && value != "." && value != "..") { "ISO contains an invalid path component." }
        require(value.none { it == '/' || it == '\\' || it.code < 0x20 || it in charArrayOf(':', '*', '?', '"', '<', '>', '|') }) {
            "ISO contains a filename that cannot be represented safely on a Windows USB: " + value
        }
        require(value.length <= 255) { "ISO filename is too long: " + value }
        return value
    }

    private fun le32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xff) or
            ((bytes[offset + 1].toLong() and 0xff) shl 8) or
            ((bytes[offset + 2].toLong() and 0xff) shl 16) or
            ((bytes[offset + 3].toLong() and 0xff) shl 24)
}
