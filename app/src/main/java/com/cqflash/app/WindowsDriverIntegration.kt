package com.cqflash.app

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/**
 * Stages Plug-and-Play drivers into an already-extracted Windows XP/2000 setup tree.
 *
 * This deliberately does not claim to integrate text-mode boot-storage drivers:
 * those require matching TXTSETUP.OEM/TXTSETUP.SIF entries and a separately
 * validated mass-storage package.
 */
object WindowsDriverIntegration {
    data class Result(
        val destination: String,
        val filesCopied: Int,
        val bytesCopied: Long,
        val winntSifUpdated: Boolean,
        val notes: List<String>
    )

    fun stageXpPnpDrivers(
        setupRoot: File,
        driverZip: File,
        maximumEntries: Int = 5000,
        maximumUnpackedBytes: Long = 1024L * 1024L * 1024L
    ): Result {
        require(setupRoot.isDirectory) { "Choose an extracted Windows 2000/XP setup folder." }
        require(driverZip.isFile && driverZip.extension.equals("zip", true)) {
            "Choose a ZIP driver package. Extracted standalone INF files are not enough."
        }

        val setupIni = listOf(
            File(setupRoot, "I386/WINNT.SIF"),
            File(setupRoot, "AMD64/WINNT.SIF")
        ).firstOrNull { it.isFile }
        require(setupIni != null) {
            "WINNT.SIF was not found. This must be an extracted Windows 2000/XP setup source."
        }

        val driverRoot = File(setupRoot, "\$OEM\$/\$1/Drivers/CQFLASH").canonicalFile
        val rootCanonical = setupRoot.canonicalFile
        require(driverRoot.path.startsWith(rootCanonical.path + File.separator)) {
            "Driver destination escaped the selected setup folder."
        }
        if (driverRoot.exists()) {
            require(driverRoot.deleteRecursively()) { "Could not clear the previous CQFLASH driver staging folder." }
        }
        require(driverRoot.mkdirs()) { "Could not create the Windows OEM driver folder." }

        var entries = 0
        var copied = 0
        var bytes = 0L
        var infCount = 0
        val buffer = ByteArray(64 * 1024)

        ZipInputStream(FileInputStream(driverZip)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= maximumEntries) { "Driver ZIP has too many entries (limit: $maximumEntries)." }
                val name = entry.name.replace('\\', '/')
                require(!name.startsWith("/") && !name.split('/').any { it == ".." }) {
                    "Unsafe path in driver ZIP: $name"
                }
                if (name.isBlank()) {
                    zip.closeEntry()
                    continue
                }
                val out = File(driverRoot, name).canonicalFile
                require(out.path.startsWith(driverRoot.path + File.separator) || out == driverRoot) {
                    "Driver ZIP contains a path outside its destination."
                }
                if (entry.isDirectory) {
                    require(out.isDirectory || out.mkdirs()) { "Could not create driver directory." }
                } else {
                    require(out.parentFile?.isDirectory == true || out.parentFile?.mkdirs() == true) {
                        "Could not create driver package folder."
                    }
                    FileOutputStream(out).use { output ->
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            bytes += count.toLong()
                            require(bytes <= maximumUnpackedBytes) {
                                "Driver ZIP expands beyond the 1 GiB safety limit."
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                    copied++
                    if (name.endsWith(".inf", true)) infCount++
                }
                zip.closeEntry()
            }
        }

        require(infCount > 0) { "The ZIP did not contain any INF files; no driver package was staged." }
        val relativePath = if (setupIni.parentFile.name.equals("AMD64", true)) {
            "Drivers\\CQFLASH"
        } else {
            "Drivers\\CQFLASH"
        }
        updateOemPnPDriversPath(setupIni, relativePath)

        return Result(
            driverRoot.absolutePath,
            copied,
            bytes,
            true,
            listOf(
                "Plug-and-Play driver files were copied into \\$OEM\\$/\\$1/Drivers/CQFLASH.",
                "WINNT.SIF was updated with OemPreinstall=Yes and OemPnPDriversPath.",
                "This does not integrate text-mode SATA/IDE drivers needed by some Windows 2000/XP installations.",
                "Check every INF for the exact computer hardware ID, Windows version and x86/x64 support before installing.",
                "This operation modifies an extracted setup folder, not an ISO file."
            )
        )
    }

    private fun updateOemPnPDriversPath(file: File, driverPath: String) {
        val charset = Charset.forName("windows-1252")
        val original = file.readText(charset)
        val lines = original.replace("\r\n", "\n").split("\n").toMutableList()
        var sectionStart = -1
        var sectionEnd = lines.size
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                if (trimmed.equals("[Unattended]", true)) {
                    sectionStart = i
                    for (j in i + 1 until lines.size) {
                        val next = lines[j].trim()
                        if (next.startsWith("[") && next.endsWith("]")) {
                            sectionEnd = j
                            break
                        }
                    }
                    break
                }
            }
        }
        if (sectionStart < 0) {
            if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
            lines.add("[Unattended]")
            sectionStart = lines.lastIndex
            sectionEnd = lines.size
        }

        val existingPaths = mutableListOf<String>()
        for (i in sectionStart + 1 until sectionEnd) {
            val line = lines[i].trim()
            if (line.startsWith("OemPnPDriversPath", true)) {
                val value = line.substringAfter("=", "").trim().trim('"')
                if (value.isNotBlank()) existingPaths.addAll(value.split(';').map { it.trim() }.filter { it.isNotBlank() })
            }
        }
        val merged = (existingPaths + driverPath).distinctBy { it.lowercase() }.joinToString(";")
        val newSection = mutableListOf(
            "[Unattended]",
            "OemPreinstall=Yes",
            "OemPnPDriversPath=\"$merged\""
        )
        val oldSection = lines.subList(sectionStart, sectionEnd).toList()
        val preserved = oldSection.drop(1).filterNot {
            it.trim().startsWith("OemPreinstall", true) ||
                it.trim().startsWith("OemPnPDriversPath", true)
        }
        newSection.addAll(preserved)
        lines.subList(sectionStart, sectionEnd).clear()
        lines.addAll(sectionStart, newSection)
        file.writeText(lines.joinToString("\r\n"), charset)
    }
}
