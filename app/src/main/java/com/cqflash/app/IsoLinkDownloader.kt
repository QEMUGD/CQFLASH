package com.cqflash.app

import android.net.Uri
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

object IsoLinkDownloader {
    private const val MAX_DOWNLOAD_BYTES = 64L * 1024L * 1024L * 1024L

    fun download(
        pastedUrl: String,
        directory: File,
        onProgress: (Long, Long) -> Unit
    ): File {
        val resolved = resolveArchivePage(pastedUrl)
        val uri = Uri.parse(resolved)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank()) {
            "Only HTTPS download links are supported."
        }
        directory.mkdirs()
        check(directory.isDirectory && directory.canWrite()) { "CQFLASH cannot write to its private download folder." }

        val connection = (URL(resolved).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20000
            readTimeout = 30000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "CQFLASH/0.4 (Android ISO downloader)")
            setRequestProperty("Accept", "application/octet-stream,application/x-iso9660-image,*/*")
        }

        val temporary = File(directory, "cqflash-download.part")
        try {
            connection.connect()
            check(connection.responseCode in 200..299) {
                "The server returned HTTP ${connection.responseCode}. Open the source page and copy its actual ISO download link."
            }
            val contentType = connection.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.US)
            val length = connection.contentLengthLong
            check(length <= MAX_DOWNLOAD_BYTES) { "The download is larger than CQFLASH's 64 GB safety limit." }
            check(contentType !in setOf("text/html", "text/plain", "application/json", "application/xml", "text/xml")) {
                "That link returned text or a webpage, not an ISO download. Copy the real .iso file URL from the website's download button."
            }
            val disposition = connection.getHeaderField("Content-Disposition").orEmpty()
            val responseName = Regex("""filename\*?=(?:UTF-8''|\\")?([^;\\"]+)""", RegexOption.IGNORE_CASE)
                .find(disposition)?.groupValues?.getOrNull(1)?.trim()?.let { Uri.decode(it.trim('"')) }.orEmpty()
            val finalUrlPath = Uri.parse(connection.url.toString()).lastPathSegment.orEmpty()
            val suggestedName = responseName.ifBlank { finalUrlPath }
            check(suggestedName.isNotBlank() && suggestedName.lowercase(Locale.US).contains(".iso")) {
                "The server did not identify this as an .iso file. Paste the direct ISO file link, not a page or a link to a text file."
            }

            var total = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        total += count
                        check(total <= MAX_DOWNLOAD_BYTES) { "Download stopped: file exceeded the 64 GB safety limit." }
                        output.write(buffer, 0, count)
                        onProgress(total, length)
                    }
                    output.fd.sync()
                }
            }
            check(total > 32768L) { "The downloaded file is too small to be an ISO." }
            check(isIso9660(temporary)) {
                "The downloaded bytes are not an ISO9660 image. CQFLASH deleted the incomplete/incorrect download; the website may have returned a text link, webpage, ZIP, or error message."
            }

            val nameFromUrl = Uri.decode(suggestedName)
            val safeName = nameFromUrl.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_")
                .take(120).ifBlank { "downloaded-image.iso" }
            val finalName = if (safeName.lowercase(Locale.US).endsWith(".iso")) safeName else "$safeName.iso"
            val destination = File(directory, finalName)
            if (destination.exists()) destination.delete()
            check(temporary.renameTo(destination)) { "ISO downloaded, but CQFLASH could not move it into its saved-file location." }
            return destination
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    private fun resolveArchivePage(pastedUrl: String): String {
        val uri = Uri.parse(pastedUrl)
        val host = uri.host.orEmpty().lowercase(Locale.US)
        if (host != "archive.org" && host != "www.archive.org") return pastedUrl
        if (uri.path.orEmpty().startsWith("/download/")) return pastedUrl

        val segments = uri.pathSegments
        val detailsIndex = segments.indexOf("details")
        val identifier = if (detailsIndex >= 0 && detailsIndex + 1 < segments.size) {
            segments[detailsIndex + 1]
        } else {
            segments.firstOrNull { it.isNotBlank() && it !in listOf("metadata", "services") }
        } ?: error("Could not find an Archive.org item identifier in that link.")

        val metadataConnection = (URL("https://archive.org/metadata/$identifier").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", "CQFLASH/0.4")
        }
        try {
            check(metadataConnection.responseCode in 200..299) {
                "Archive.org could not provide metadata for this item (HTTP ${metadataConnection.responseCode})."
            }
            val json = metadataConnection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val files = JSONObject(json).optJSONArray("files")
                ?: error("Archive.org did not list downloadable files for this item.")
            val candidates = (0 until files.length()).mapNotNull { index ->
                val item = files.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name")
                if (name.lowercase(Locale.US).endsWith(".iso") && item.optString("source") != "metadata") name else null
            }
            val chosen = candidates.firstOrNull()
                ?: error("This Archive.org item has no .iso file. Choose an item that contains an ISO.")
            return "https://archive.org/download/$identifier/${Uri.encode(chosen)}"
        } finally {
            metadataConnection.disconnect()
        }
    }

    private fun isIso9660(file: File): Boolean {
        java.io.RandomAccessFile(file, "r").use { input ->
            if (input.length() < 32768L + 7L) return false
            input.seek(32768L)
            val descriptor = ByteArray(7)
            input.readFully(descriptor)
            return descriptor[0].toInt() == 1 &&
                descriptor.copyOfRange(1, 6).toString(Charsets.US_ASCII) == "CD001" &&
                descriptor[6].toInt() == 1
        }
    }
}
