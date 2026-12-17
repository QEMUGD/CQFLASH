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
    val notes: List<String>,
    val betaExpiryHints: List<String>
)

data class InfInspection(
    val infFiles: Int,
    val matchedHardwareIds: List<String>,
    val declaredModels: List<String>,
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
            while (skipped < 16L * SECTOR) {\n                val n = input.skip(16L * SECTOR - skipped)\n                if (n <= 0L) { if (input.read() < 0) break else skipped++ } else skipped += n\n            }\n            for (lba in 16L..255L) {
                var offset = 0
                while (offset < SECTOR) {
                    val count = input.read(sector, offset, SECTOR - offset)
                    if (count < 0) break
                    offset += count
                }
                if (offset < SECTOR) break
                val id = String(sector, 1, 5, Charsets.US_ASCII)
                if (id == "CD001" && sector[6].toInt() == 1) {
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
            }
        } ?: error("Cannot open selected ISO.")
        if (!pvd) notes.add("ISO9660 primary volume descriptor was not found in the inspected range.")
        if (!elTorito) notes.add("No El Torito boot record found in sectors 16–255. This does not rule out other image formats.")
        else notes.add("El Torito boot record found. Boot catalog LBA: " + catalog)
        if (pvd && elTorito) notes.add("Image contains standard ISO9660 and El Torito boot metadata; catalog and boot image still need validation.")
        scanHints(resolver, uri, hints)
        return IsoInspection(pvd, elTorito, catalog, notes, hints.distinct())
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
        "PCI\\VEN_168C&DEV_002B&SUBSYS_3040103C", // CQ71 Atheros AR9285
        "PCI\\\\VEN_10DE&DEV_06EF",                 // CQ71 NVIDIA
        "HDAUDIO\\FUNC_01&VEN_10DE&DEV_0003",     // CQ71 NVIDIA HDMI audio
        "PCI\\\\VEN_8086&DEV_2929",                 // common ICH9M AHCI; confirm actual controller
        "PCI\\\\VEN_8086&DEV_3B29",                 // common T410 5-series AHCI; confirm actual controller
        "PCI\\\\VEN_8086&DEV_4239",                 // Intel Wi-Fi 1000 family
        "PCI\\\\VEN_8086&DEV_4238"                  // Intel Wi-Fi 6000 family
    )

    fun inspect(resolver: ContentResolver, uri: Uri, fileName: String): InfInspection {
        val infTexts = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (fileName.endsWith(".inf", true)) {
            resolver.openInputStream(uri)?.bufferedReader(Charset.forName("windows-1252"))?.use { infTexts.add(it.readText()) }
        } else {
            resolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".inf", true)) {
                            val bytes = zip.readBytes()
                            infTexts.add(String(bytes, Charset.forName("windows-1252")))
                        }
                        entry = zip.nextEntry
                    }
                }
            }
        }
        if (infTexts.isEmpty()) warnings.add("No INF files found. Select an extracted INF or a ZIP containing driver files.")
        if (infTexts.size > 500) warnings.add("Large INF count; only the first 500 entries are examined.")
        val combined = infTexts.take(500).joinToString("\\n").uppercase()
        val matches = knownIds.filter { combined.contains(it.uppercase()) }
        val models = combined.lineSequence()
            .filter { it.contains("=") && (it.contains("AR9285") || it.contains("NVS") || it.contains("QUADRO") || it.contains("ICH9") || it.contains("MOBILE EXPRESS")) }
            .take(20).map { it.trim() }.toList()
        if (matches.isEmpty()) warnings.add("No known CQ71/T410 hardware ID matched. This does not prove the driver is incompatible.")
        warnings.add("Preliminary INF text scan only: catalog signature, OS decoration, architecture, dependencies and actual installation have not been verified.")
        return InfInspection(infTexts.size, matches, models, warnings)
    }
}
