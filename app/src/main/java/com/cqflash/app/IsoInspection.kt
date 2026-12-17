package com.cqflash.app

import android.net.Uri
import android.content.ContentResolver
import java.io.BufferedInputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

data class IsoInspection(
    val hasPrimaryVolumeDescriptor: Boolean,
    val hasElToritoBootRecord: Boolean,
    val bootCatalogLba: Long?,
    val bootCatalogChecksumValid: Boolean?,
    val biosBootEntryFound: Boolean,
    val bootImageLba: Long?,
    val notes: List<String>,
    val betaExpiryHints: List<String>
)

data class InfInspection(
    val infFiles: Int,
    val matchedHardwareIds: List<String>,
    val declaredModels: List<String>,
    val architectureSections: List<String>,
    val osInstallSections: List<String>,
    val payloadFiles: List<String>,
    val warnings: List<String>
)

object IsoInspector {
    private const val SECTOR = 2048

    fun inspect(resolver: ContentResolver, uri: Uri): IsoInspection {
        val notes = mutableListOf<String>()
        val hints = mutableListOf<String>()
        var pvd = false
        var elTorito = false
        var catalog: Long? = null
        resolver.openInputStream(uri)?.use { raw ->
            val input = BufferedInputStream(raw)
            val sector = ByteArray(SECTOR)
            var skipped = 0L
            while (skipped < 16L * SECTOR) {
                val n = input.skip(16L * SECTOR - skipped)
                if (n <= 0L) { if (input.read() < 0) break else skipped++ } else skipped += n
            }
            for (lba in 16L..255L) {
                var offset = 0
                while (offset < SECTOR) {
                    val count = input.read(sector, offset, SECTOR - offset)
                    if (count < 0) break
                    offset += count
                }
                if (offset < SECTOR) break
                if (String(sector, 1, 5, Charsets.US_ASCII) == "CD001" && (sector[6].toInt() and 0xff) == 1) {
                    when (sector[0].toInt() and 0xff) {
                        1 -> pvd = true
                        0 -> {
                            val systemId = String(sector, 7, 32, Charsets.US_ASCII).trim()
                            if (systemId.contains("EL TORITO", ignoreCase = true)) {
                                elTorito = true
                                catalog = (sector[71].toLong() and 0xff) or
                                    ((sector[72].toLong() and 0xff) shl 8) or
                                    ((sector[73].toLong() and 0xff) shl 16) or
                                    ((sector[74].toLong() and 0xff) shl 24)
                            }
                        }
                    }
                }
                if ((sector[0].toInt() and 0xff) == 255) break
            }
        } ?: error("Cannot open selected ISO.")
        var checksumValid: Boolean? = null
        var biosEntry = false
        var bootImage: Long? = null
        if (!pvd) notes.add("ISO9660 primary volume descriptor was not found in the inspected range.")
        if (!elTorito) notes.add("No El Torito boot record found in sectors 16–255. This does not rule out other image formats.")
        else {
            notes.add("El Torito boot record found. Boot catalog LBA: " + catalog)
            if (catalog != null) {
                val catalogBytes = readAt(resolver, uri, catalog!! * SECTOR, 64)
                if (catalogBytes == null) {
                    notes.add("Boot catalog could not be read; the LBA may be outside the image.")
                } else {
                    val sum = (0 until 16).sumOf { i ->
                        ((catalogBytes[i * 2].toInt() and 0xff) or
                            ((catalogBytes[i * 2 + 1].toInt() and 0xff) shl 8))
                    } and 0xffff
                    checksumValid = sum == 0 &&
                        (catalogBytes[0].toInt() and 0xff) == 1 &&
                        (catalogBytes[30].toInt() and 0xff) == 0x55 &&
                        (catalogBytes[31].toInt() and 0xff) == 0xaa
                    val platform = catalogBytes[1].toInt() and 0xff
                    notes.add("Boot catalog validation entry: " +
                        if (checksumValid == true) "valid checksum / signature" else "INVALID or unrecognized checksum / signature")
                    if (platform == 0) {
                        val entry = 32
                        val indicator = catalogBytes[entry].toInt() and 0xff
                        val sectors = (catalogBytes[entry + 6].toInt() and 0xff) or
                            ((catalogBytes[entry + 7].toInt() and 0xff) shl 8)
                        val lba = (catalogBytes[entry + 8].toLong() and 0xff) or
                            ((catalogBytes[entry + 9].toLong() and 0xff) shl 8) or
                            ((catalogBytes[entry + 10].toLong() and 0xff) shl 16) or
                            ((catalogBytes[entry + 11].toLong() and 0xff) shl 24)
                        if (indicator == 0x88 && sectors > 0) {
                            biosEntry = true
                            bootImage = lba
                            notes.add("BIOS x86 boot entry found: image LBA $lba, initial load sectors $sectors.")
                        } else {
                            notes.add("Default catalog entry is not marked as a bootable BIOS x86 entry.")
                        }
                    } else {
                        notes.add("Boot catalog platform ID is $platform (not the standard x86 BIOS platform).")
                    }
                }
            }
        }
        scanHints(resolver, uri, hints)
        return IsoInspection(pvd, elTorito, catalog, checksumValid, biosEntry, bootImage, notes, hints.distinct())
    }


    private fun readAt(resolver: ContentResolver, uri: Uri, offset: Long, length: Int): ByteArray? {
        resolver.openInputStream(uri)?.use { input ->
            var remaining = offset
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped > 0) remaining -= skipped
                else {
                    if (input.read() < 0) return null
                    remaining--
                }
            }
            val result = ByteArray(length)
            var count = 0
            while (count < length) {
                val n = input.read(result, count, length - count)
                if (n < 0) return null
                count += n
            }
            return result
        }
        return null
    }

    private fun scanHints(resolver: ContentResolver, uri: Uri, output: MutableList<String>) {
        val patterns = listOf(
            "timebomb", "expiration date", "evaluation period", "evaluation copy",
            "this pre-release version of windows", "license has expired",
            "beta expires", "expiration"
        )
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(1024 * 1024)
            var carry = ""
            var total = 0L
            while (total < 64L * 1024L * 1024L) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                val ascii = String(buffer, 0, n, Charsets.ISO_8859_1)
                val utf16 = String(buffer, 0, n - (n % 2), Charsets.UTF_16LE)
                val text = (carry + ascii + " " + utf16).lowercase()
                patterns.filter { text.contains(it) }.forEach { output.add("Possible beta-expiration text: " + it) }
                carry = text.takeLast(128)
            }
        }
    }
}

object DriverInfInspector {
    private val knownIds = listOf(
        "PCI\\VEN_168C&DEV_002B&SUBSYS_3040103C",
        "PCI\\VEN_10DE&DEV_06EF",
        "HDAUDIO\\FUNC_01&VEN_10DE&DEV_0003",
        "PCI\\VEN_8086&DEV_2929",
        "PCI\\VEN_8086&DEV_3B29",
        "PCI\\VEN_8086&DEV_4239",
        "PCI\\VEN_8086&DEV_4238"
    )

    fun inspect(resolver: ContentResolver, uri: Uri, fileName: String): InfInspection {
        val infTexts = mutableListOf<String>()
        val payload = linkedSetOf<String>()
        val warnings = mutableListOf<String>()
        if (fileName.endsWith(".inf", true)) {
            resolver.openInputStream(uri)?.bufferedReader(Charset.forName("windows-1252"))?.use { infTexts.add(it.readText()) }
        } else {
            resolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zip ->
                    var entry = zip.nextEntry
                    var examined = 0
                    while (entry != null && examined < 5000) {
                        examined++
                        if (!entry.isDirectory) {
                            val lower = entry.name.lowercase()
                            if (lower.endsWith(".inf") && infTexts.size < 500) {
                                infTexts.add(String(zip.readBytes(), Charset.forName("windows-1252")))
                            } else if (lower.endsWith(".sys") || lower.endsWith(".cat") || lower.endsWith(".dll")) {
                                if (payload.size < 100) payload.add(entry.name)
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                    if (entry != null) warnings.add("ZIP scan stopped after 5,000 entries.")
                }
            }
        }
        if (infTexts.isEmpty()) warnings.add("No INF files found. Select an extracted INF or a ZIP containing driver files.")
        if (infTexts.size >= 500) warnings.add("INF scan limit reached (500 files).")
        val combined = infTexts.joinToString("\n").uppercase()
        val matches = knownIds.filter { combined.contains(it.uppercase()) }
        val models = combined.lineSequence()
            .filter { it.contains("=") && (it.contains("AR9285") || it.contains("NVS") || it.contains("QUADRO") || it.contains("ICH9") || it.contains("MOBILE EXPRESS")) }
            .take(20).map { it.trim() }.toList()
        val arch = listOf("NTX86", "NTAMD64", "NTIA64", "NTARM64").filter { combined.contains(".$it") || combined.contains(".$it.") }
        val osSections = listOf("NT.5.0", "NT.5.1", "NT.5.2", "NT.6.0", "NT.6.1", "NT.6.2", "NT.6.3", "NT.10.0")
            .filter { combined.contains(it) }
        if (matches.isEmpty()) warnings.add("No known CQ71/T410 hardware ID matched. This does not prove the driver is incompatible.")
        if (payload.isEmpty()) warnings.add("No .SYS, .CAT or .DLL payload files were found in the selected ZIP. An INF alone is not a complete driver package.")
        warnings.add("INF section scan is preliminary: decorated sections can be complex, and this tool does not verify catalog signatures, dependencies, or actual installation.")
        warnings.add("This report does not integrate drivers into Windows setup media.")
        return InfInspection(infTexts.size, matches, models, arch, osSections, payload.toList(), warnings)
    }
}
