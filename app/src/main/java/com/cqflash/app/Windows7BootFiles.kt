package com.cqflash.app

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Extracts the original Windows 7 boot payload using the same ISO9660/Joliet
 * scanner as the full USB creator. No boot files are synthesized or renamed
 * inside the source ISO.
 */
object Windows7BootFiles {
    private val wanted = setOf("BOOTMGR", "BOOT/BCD", "BOOT/BOOT.SDI", "SOURCES/BOOT.WIM")

    fun extract(resolver: ContentResolver, uri: Uri, destination: File): List<File> {
        val prepared = Windows7InstallerImage.prepare(
            resolver,
            uri,
            destination.parentFile ?: destination,
            -1L
        ) { _, _ -> }

        try {
            val files = prepared.entries
                .filterNot { it.isDirectory }
                .associateBy { it.path.replace('\\', '/').uppercase(Locale.US) }

            val missing = wanted - files.keys
            check(missing.isEmpty()) {
                "Windows 7 boot files are missing from both ISO9660 and Joliet directory listings: " +
                    missing.joinToString()
            }

            destination.mkdirs()
            val outputs = ArrayList<File>()
            RandomAccessFile(prepared.file, "r").use { iso ->
                for (path in wanted) {
                    val entry = files.getValue(path)
                    val output = File(destination, path.lowercase(Locale.US))
                    output.parentFile?.mkdirs()
                    iso.seek(entry.sourceOffset)
                    output.outputStream().buffered().use { out ->
                        val buffer = ByteArray(1024 * 1024)
                        var remaining = entry.size
                        while (remaining > 0L) {
                            val count = minOf(buffer.size.toLong(), remaining).toInt()
                            iso.readFully(buffer, 0, count)
                            out.write(buffer, 0, count)
                            remaining -= count.toLong()
                        }
                    }
                    check(output.length() == entry.size) {
                        "Extracted boot file did not match its ISO size: " + path
                    }
                    outputs.add(output)
                }
            }
            return outputs
        } finally {
            prepared.cleanup()
        }
    }
}
