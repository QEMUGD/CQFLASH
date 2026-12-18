package com.cqflash.app

import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.min

/**
 * Writes a complete ISO9660 Windows 7 setup tree to an already formatted FAT32
 * MBR partition. Data is read back before the FAT copies and boot code are committed.
 */
internal class Fat32InstallerWriter(
    private val readBlocks: (Long, Int) -> ByteArray,
    private val writeBlocks: (Long, ByteArray, Int) -> Unit,
    private val sync: () -> Unit
) {
    private data class Source(val size: Long, val isoOffset: Long? = null, val bytes: ByteArray? = null)

    private class Node(val name: String, val directory: Boolean, val source: Source? = null) {
        val children = ArrayList<Node>()
        var parent: Node? = null
        var shortName = ByteArray(11) { 0x20 }
        var needsLongName = false
        var clusters = LongArray(0)
    }

    private lateinit var fat: ByteArray
    private var bytesPerSector = 512
    private var sectorsPerCluster = 0
    private var clusterBytes = 0
    private var partitionStart = 0L
    private var fatStart = 0L
    private var fatSectors = 0L
    private var fatCount = 0
    private var dataStart = 0L
    private var maxCluster = 0L
    private var nextFreeCluster = 3L

    fun write(
        capacity: DiskCapacity,
        isoFile: java.io.File,
        entries: List<Windows7IsoEntry>,
        grldrMbr: ByteArray,
        grldr: ByteArray,
        menuLst: ByteArray,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ) {
        require(capacity.blockSize == 512) { "Windows 7 Legacy BIOS writing requires 512-byte sectors." }
        require(grldrMbr.size >= 440 && grldr.isNotEmpty() && menuLst.isNotEmpty()) {
            "The bundled GRUB4DOS boot files are missing or incomplete."
        }
        check(entries.isNotEmpty()) { "No Windows 7 setup files were found in the ISO." }

        onStatus("Checking the FAT32 partition")
        val mbr = readBlocks(0L, 1)
        check(u8(mbr[510]) == 0x55 && u8(mbr[511]) == 0xAA) {
            "Card has no valid MBR. Format it as FAT32 first."
        }
        val partitionOffset = 446
        val partitionType = u8(mbr[partitionOffset + 4])
        require(partitionType == 0x0B || partitionType == 0x0C) {
            "First MBR partition is not FAT32. Format the card as FAT32 first."
        }
        partitionStart = le32(mbr, partitionOffset + 8)
        val partitionSectors = le32(mbr, partitionOffset + 12)
        require(partitionStart > 0L && partitionSectors > 0L &&
            partitionStart + partitionSectors <= capacity.totalBlocks
        ) { "FAT32 partition is outside the card." }

        val boot = readBlocks(partitionStart, 1)
        bytesPerSector = le16(boot, 11)
        sectorsPerCluster = u8(boot[13])
        val reserved = le16(boot, 14)
        fatCount = u8(boot[16])
        fatSectors = le32(boot, 36)
        val rootCluster = le32(boot, 44)
        val totalSectors = if (le16(boot, 19) != 0) le16(boot, 19).toLong() else le32(boot, 32)
        require(bytesPerSector == 512 && sectorsPerCluster in 1..128 &&
            (sectorsPerCluster and (sectorsPerCluster - 1)) == 0 &&
            reserved >= 2 && fatCount in 1..2 && fatSectors > 0 && rootCluster >= 2
        ) { "Card has an unsupported FAT32 layout. Use CQFLASH's FAT32 formatter." }
        require(totalSectors <= partitionSectors && totalSectors > reserved + fatCount * fatSectors) {
            "FAT32 volume size does not match the partition."
        }
        clusterBytes = bytesPerSector * sectorsPerCluster
        fatStart = partitionStart + reserved
        dataStart = fatStart + fatCount * fatSectors
        maxCluster = ((totalSectors - reserved - fatCount * fatSectors) / sectorsPerCluster) + 1L
        require(maxCluster >= rootCluster && maxCluster < 0x0FFFFFF0L) {
            "FAT32 cluster range is invalid."
        }
        val fatByteCount = fatSectors * bytesPerSector
        require(fatByteCount in 512L..(64L * 1024L * 1024L)) {
            "FAT32 allocation table is too large for this writer."
        }
        fat = ByteArray(fatByteCount.toInt())
        require((maxCluster + 1L) * 4L <= fatByteCount) {
            "The FAT32 allocation table is too small for the declared volume."
        }
        var fatOffset = 0L
        while (fatOffset < fatSectors) {
            val count = min(32L, fatSectors - fatOffset).toInt()
            val block = readBlocks(fatStart + fatOffset, count)
            block.copyInto(fat, (fatOffset * bytesPerSector).toInt())
            fatOffset += count
        }
        check(fatEntry(rootCluster) >= 0x0FFFFFF8L) {
            "FAT32 root directory cluster is not allocated. Reformat the card."
        }

        onStatus("Preparing the Windows 7 file tree")
        val root = Node("", true)
        val byPath = HashMap<String, Node>()

        fun ensureDirectory(path: String): Node {
            var current = root
            var accumulated = ""
            for (part in path.split('/').filter { it.isNotEmpty() }) {
                accumulated = if (accumulated.isEmpty()) part else accumulated + "/" + part
                val key = accumulated.uppercase(Locale.US)
                val existing = byPath[key]
                if (existing != null) {
                    check(existing.directory) { "A file conflicts with a setup folder: " + accumulated }
                    current = existing
                } else {
                    val child = Node(part, true)
                    child.parent = current
                    current.children.add(child)
                    byPath[key] = child
                    current = child
                }
            }
            return current
        }

        entries.filter { it.isDirectory }.sortedBy { it.path.count { c -> c == '/' } }.forEach {
            ensureDirectory(it.path)
        }
        entries.filterNot { it.isDirectory }.forEach { entry ->
            val parentPath = entry.path.substringBeforeLast('/', "")
            val fileName = entry.path.substringAfterLast('/')
            check(fileName.isNotBlank()) { "ISO contains a file with an empty name." }
            val parent = ensureDirectory(parentPath)
            val key = entry.path.uppercase(Locale.US)
            check(!byPath.containsKey(key)) { "Duplicate setup file path: " + entry.path }
            val child = Node(fileName, false, Source(entry.size, entry.sourceOffset, null))
            child.parent = parent
            parent.children.add(child)
            byPath[key] = child
        }

        val grldrNode = Node("GRLDR", false, Source(grldr.size.toLong(), null, grldr))
        val menuNode = Node("MENU.LST", false, Source(menuLst.size.toLong(), null, menuLst))
        check(!byPath.containsKey("GRLDR") && !byPath.containsKey("MENU.LST")) {
            "Windows ISO unexpectedly contains a GRUB4DOS boot file."
        }
        grldrNode.parent = root
        menuNode.parent = root
        root.children.add(grldrNode)
        root.children.add(menuNode)

        assignShortNames(root)

        val files = ArrayList<Node>()
        val directories = ArrayList<Node>()
        fun collect(node: Node) {
            if (node.directory) {
                directories.add(node)
                node.children.forEach(::collect)
            } else files.add(node)
        }
        collect(root)

        nextFreeCluster = maxOf(3L, rootCluster + 1L)
        files.forEach { node ->
            val size = node.source?.size ?: 0L
            require(size in 0L..0xFFFFFFFFL) { "FAT32 cannot store a setup file over 4 GiB." }
            val count = if (size == 0L) 0L else ceilDiv(size, clusterBytes.toLong())
            require(count <= Int.MAX_VALUE.toLong()) { "A setup file requires too many FAT32 clusters." }
            node.clusters = if (count == 0L) LongArray(0) else allocateChain(count.toInt())
        }

        for (directory in directories) {
            val entriesNeeded = directory.children.sumOf { 1 + lfnEntryCount(it) } +
                if (directory === root) 0 else 2
            val bytesNeeded = entriesNeeded.toLong() * 32L
            val clusterCount = maxOf(1L, ceilDiv(bytesNeeded, clusterBytes.toLong()))
            require(clusterCount <= Int.MAX_VALUE.toLong()) { "A setup directory is too large." }
            directory.clusters = if (directory === root) {
                val extra = clusterCount.toInt() - 1
                val chain = if (extra > 0) allocateChain(extra) else LongArray(0)
                val result = LongArray(clusterCount.toInt())
                result[0] = rootCluster
                chain.copyInto(result, 1)
                linkExistingRoot(result)
                result
            } else {
                allocateChain(clusterCount.toInt())
            }
        }

        val directoryBuffers = HashMap<Node, ByteArray>()
        var directoryBytesTotal = 0L
        directories.forEach { directory ->
            val buffer = buildDirectory(directory)
            directoryBuffers[directory] = buffer
            directoryBytesTotal += buffer.size.toLong()
        }
        val fileBytesTotal = files.sumOf { it.source?.size ?: 0L }
        val fatBytesTotal = fat.size.toLong() * fatCount.toLong()
        val workTotal = maxOf(1L, fileBytesTotal + directoryBytesTotal + fatBytesTotal + 1024L)
        var completed = 0L

        RandomAccessFile(isoFile, "r").use { iso ->
            for (node in files) {
                val source = node.source ?: continue
                if (source.size == 0L) continue
                onStatus("Writing " + node.name)
                writeFile(node, source, iso) { amount ->
                    completed += amount
                    onProgress(completed, workTotal)
                }
            }
        }

        directories.forEach { directory ->
            val bytes = directoryBuffers.getValue(directory)
            onStatus("Writing folder " + if (directory === root) "/" else directory.name)
            writeClusterData(directory.clusters, bytes) { amount ->
                completed += amount
                onProgress(completed, workTotal)
            }
        }

        onStatus("Writing and verifying both FAT32 tables")
        var copy = 0
        while (copy < fatCount) {
            var sectorOffset = 0L
            while (sectorOffset < fatSectors) {
                val count = min(32L, fatSectors - sectorOffset).toInt()
                val from = (sectorOffset * bytesPerSector).toInt()
                val length = count * bytesPerSector
                val chunk = fat.copyOfRange(from, from + length)
                val lba = fatStart + copy * fatSectors + sectorOffset
                writeBlocks(lba, chunk, count)
                check(readBlocks(lba, count).contentEquals(chunk)) {
                    "FAT32 table verification failed near sector " + sectorOffset + "."
                }
                completed += length
                onProgress(completed, workTotal)
                sectorOffset += count
            }
            copy++
        }

        updateFsInfo(boot, maxCluster)
        onStatus("Installing Legacy BIOS boot code")
        grldrMbr.copyInto(mbr, destinationOffset = 0, startIndex = 0, endIndex = 440)
        mbr[partitionOffset] = 0x80.toByte()
        writeBlocks(0L, mbr, 1)
        sync()
        check(readBlocks(0L, 1).contentEquals(mbr)) { "GRUB4DOS MBR verification failed." }
        onProgress(workTotal, workTotal)
        onStatus("Windows 7 installer files and Legacy BIOS boot code verified")
    }

    private fun updateFsInfo(boot: ByteArray, maxClusterValue: Long) {
        val fsInfoSector = le16(boot, 48)
        val backupBootSector = le16(boot, 50)
        if (fsInfoSector <= 0 || fsInfoSector >= le16(boot, 14)) return
        val locations = linkedSetOf(partitionStart + fsInfoSector.toLong())
        if (backupBootSector > 0 && backupBootSector + fsInfoSector < le16(boot, 14)) {
            locations.add(partitionStart + backupBootSector + fsInfoSector.toLong())
        }
        for (lba in locations) {
            val info = readBlocks(lba, 1)
            if (le32(info, 0) != 0x41615252L || le32(info, 484) != 0x61417272L) continue
            putLe32(info, 488, 0xFFFFFFFFL)
            putLe32(info, 492, if (nextFreeCluster <= maxClusterValue) nextFreeCluster else 0xFFFFFFFFL)
            writeBlocks(lba, info, 1)
            check(readBlocks(lba, 1).contentEquals(info)) { "FAT32 FSInfo verification failed." }
        }
    }

    private fun assignShortNames(directory: Node) {
        val used = HashSet<String>()
        for (child in directory.children) {
            val generated = makeShortName(child.name, used)
            child.shortName = generated.first
            child.needsLongName = generated.second
            if (child.directory) assignShortNames(child)
        }
    }

    private fun makeShortName(name: String, used: MutableSet<String>): Pair<ByteArray, Boolean> {
        val dot = name.lastIndexOf('.').takeIf { it > 0 }
        val rawBase = if (dot == null) name else name.substring(0, dot)
        val rawExt = if (dot == null) "" else name.substring(dot + 1)
        val base = rawBase.uppercase(Locale.US)
        val ext = rawExt.uppercase(Locale.US)
        val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_$%'-@{}~!#()&^"
        val canUseDirect = base.isNotEmpty() && base.length <= 8 && ext.length <= 3 &&
            base.all { it in allowed } && ext.all { it in allowed }
        if (canUseDirect) {
            val result = ByteArray(11) { 0x20 }
            base.toByteArray(Charsets.US_ASCII).copyInto(result, 0)
            ext.toByteArray(Charsets.US_ASCII).copyInto(result, 8)
            if (used.add(result.toHex())) return result to false
        }

        val safeBase = rawBase.uppercase(Locale.US).map { if (it in 'A'..'Z' || it in '0'..'9') it else '_' }
            .joinToString("").trim('_').ifEmpty { "FILE" }
        val safeExt = rawExt.uppercase(Locale.US).map { if (it in 'A'..'Z' || it in '0'..'9') it else '_' }
            .joinToString("").take(3)
        for (number in 1..999999) {
            val suffix = "~" + number
            val aliasBase = safeBase.take((8 - suffix.length).coerceAtLeast(1)) + suffix
            val result = ByteArray(11) { 0x20 }
            aliasBase.toByteArray(Charsets.US_ASCII).copyInto(result, 0)
            safeExt.toByteArray(Charsets.US_ASCII).copyInto(result, 8)
            if (used.add(result.toHex())) return result to true
        }
        error("Could not create a unique FAT32 filename for " + name)
    }

    private fun buildDirectory(directory: Node): ByteArray {
        val count = directory.children.sumOf { 1 + lfnEntryCount(it) } +
            if (directory.name.isEmpty()) 0 else 2
        val requiredBytes = count * 32
        val allocatedBytes = directory.clusters.size * clusterBytes
        check(requiredBytes <= allocatedBytes) { "Directory allocation was too small." }
        val output = ByteArray(allocatedBytes)
        var position = 0
        if (directory.name.isNotEmpty()) {
            val dot = ByteArray(32)
            for (index in 0 until 11) dot[index] = 0x20
            dot[0] = '.'.code.toByte()
            dot[11] = 0x10
            putCluster(dot, directory.clusters.first())
            dot.copyInto(output, position)
            position += 32

            val dotDot = ByteArray(32)
            for (index in 0 until 11) dotDot[index] = 0x20
            dotDot[0] = '.'.code.toByte()
            dotDot[1] = '.'.code.toByte()
            dotDot[11] = 0x10
            putCluster(dotDot, directory.parent?.clusters?.firstOrNull() ?: 2L)
            dotDot.copyInto(output, position)
            position += 32
        }

        for (child in directory.children) {
            if (child.needsLongName) {
                makeLongNameEntries(child.name, lfnChecksum(child.shortName)).forEach { entry ->
                    entry.copyInto(output, position)
                    position += 32
                }
            }
            val entry = ByteArray(32)
            child.shortName.copyInto(entry, 0)
            entry[11] = if (child.directory) 0x10 else 0x20
            putCluster(entry, child.clusters.firstOrNull() ?: 0L)
            putLe32(entry, 28, if (child.directory) 0L else (child.source?.size ?: 0L))
            setCurrentDateTime(entry)
            entry.copyInto(output, position)
            position += 32
        }
        return output
    }

    private fun lfnEntryCount(node: Node): Int {
        if (!node.needsLongName) return 0
        val units = node.name.length
        return if (units % 13 == 0) units / 13 else units / 13 + 1
    }

    private fun makeLongNameEntries(name: String, checksum: Int): List<ByteArray> {
        val units = name.toCharArray()
        val count = if (units.size % 13 == 0) units.size / 13 else units.size / 13 + 1
        val offsets = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
        val result = ArrayList<ByteArray>(count)
        for (sequence in count downTo 1) {
            val entry = ByteArray(32) { 0xFF.toByte() }
            entry[0] = (sequence or if (sequence == count) 0x40 else 0).toByte()
            entry[11] = 0x0F
            entry[12] = 0
            entry[13] = checksum.toByte()
            putLe16(entry, 26, 0)
            for (index in 0 until 13) {
                val charIndex = (sequence - 1) * 13 + index
                val value = when {
                    charIndex < units.size -> units[charIndex].code
                    charIndex == units.size -> 0
                    else -> 0xFFFF
                }
                putLe16(entry, offsets[index], value)
            }
            result.add(entry)
        }
        return result
    }

    private fun lfnChecksum(name: ByteArray): Int {
        var sum = 0
        for (value in name) {
            sum = (((sum and 1) shl 7) or (sum ushr 1)) + u8(value)
            sum = sum and 0xFF
        }
        return sum
    }

    private fun putCluster(entry: ByteArray, cluster: Long) {
        putLe16(entry, 20, ((cluster ushr 16) and 0xFFFF).toInt())
        putLe16(entry, 26, (cluster and 0xFFFF).toInt())
    }

    private fun setCurrentDateTime(entry: ByteArray) {
        val date = java.util.Calendar.getInstance()
        val year = (date.get(java.util.Calendar.YEAR) - 1980).coerceIn(0, 127)
        val fatDate = (year shl 9) or ((date.get(java.util.Calendar.MONTH) + 1) shl 5) or
            date.get(java.util.Calendar.DAY_OF_MONTH)
        val fatTime = (date.get(java.util.Calendar.HOUR_OF_DAY) shl 11) or
            (date.get(java.util.Calendar.MINUTE) shl 5) or (date.get(java.util.Calendar.SECOND) / 2)
        putLe16(entry, 14, fatTime)
        putLe16(entry, 16, fatDate)
        putLe16(entry, 18, fatDate)
        putLe16(entry, 22, fatTime)
        putLe16(entry, 24, fatDate)
    }

    private fun writeFile(
        node: Node,
        source: Source,
        iso: RandomAccessFile,
        onProgress: (Long) -> Unit
    ) {
        if (node.clusters.isEmpty()) return
        var fileOffset = 0L
        var clusterIndex = 0
        val clustersPerChunk = maxOf(1, 128 / sectorsPerCluster)
        while (clusterIndex < node.clusters.size) {
            var run = 1
            while (clusterIndex + run < node.clusters.size &&
                run < clustersPerChunk &&
                node.clusters[clusterIndex + run] == node.clusters[clusterIndex] + run
            ) run++
            val blockCount = run * sectorsPerCluster
            val buffer = ByteArray(blockCount * bytesPerSector)
            val valid = min(source.size - fileOffset, buffer.size.toLong()).toInt()
            if (valid > 0) {
                val inline = source.bytes
                if (inline != null) {
                    inline.copyInto(buffer, 0, fileOffset.toInt(), fileOffset.toInt() + valid)
                } else {
                    val offset = source.isoOffset ?: error("File source offset is missing.")
                    iso.seek(offset + fileOffset)
                    iso.readFully(buffer, 0, valid)
                }
            }
            val lba = dataStart + (node.clusters[clusterIndex] - 2L) * sectorsPerCluster
            writeBlocks(lba, buffer, blockCount)
            check(readBlocks(lba, blockCount).contentEquals(buffer)) {
                "File verification failed while writing " + node.name + "."
            }
            fileOffset += valid.toLong()
            onProgress(valid.toLong())
            clusterIndex += run
        }
        check(fileOffset == source.size) { "Source ISO ended early while writing " + node.name + "." }
    }

    private fun writeClusterData(
        clusters: LongArray,
        data: ByteArray,
        onProgress: (Long) -> Unit
    ) {
        var offset = 0
        var clusterIndex = 0
        val clustersPerChunk = maxOf(1, 128 / sectorsPerCluster)
        while (clusterIndex < clusters.size) {
            var run = 1
            while (clusterIndex + run < clusters.size &&
                run < clustersPerChunk &&
                clusters[clusterIndex + run] == clusters[clusterIndex] + run
            ) run++
            val blockCount = run * sectorsPerCluster
            val buffer = ByteArray(blockCount * bytesPerSector)
            val amount = min(buffer.size, data.size - offset)
            if (amount > 0) data.copyInto(buffer, 0, offset, offset + amount)
            val lba = dataStart + (clusters[clusterIndex] - 2L) * sectorsPerCluster
            writeBlocks(lba, buffer, blockCount)
            check(readBlocks(lba, blockCount).contentEquals(buffer)) {
                "Directory verification failed."
            }
            offset += amount
            onProgress(amount.toLong())
            clusterIndex += run
        }
        check(offset == data.size) { "Directory data length did not match its allocation." }
    }

    private fun allocateChain(count: Int): LongArray {
        require(count > 0)
        val result = LongArray(count)
        var index = 0
        while (index < count) {
            while (nextFreeCluster <= maxCluster && fatEntry(nextFreeCluster) != 0L) nextFreeCluster++
            check(nextFreeCluster <= maxCluster) {
                "The card does not have enough free FAT32 space for this Windows installer."
            }
            val cluster = nextFreeCluster++
            result[index] = cluster
            setFatEntry(cluster, 0x0FFFFFFFL)
            if (index > 0) setFatEntry(result[index - 1], cluster)
            index++
        }
        return result
    }

    private fun linkExistingRoot(clusters: LongArray) {
        for (index in clusters.indices) {
            setFatEntry(clusters[index], if (index == clusters.lastIndex) 0x0FFFFFFFL else clusters[index + 1])
        }
    }

    private fun fatEntry(cluster: Long): Long {
        val offset = (cluster * 4L).toInt()
        return le32(fat, offset) and 0x0FFFFFFFL
    }

    private fun setFatEntry(cluster: Long, value: Long) {
        val offset = (cluster * 4L).toInt()
        val reserved = le32(fat, offset) and 0xF0000000L
        putLe32(fat, offset, reserved or (value and 0x0FFFFFFFL))
    }

    private fun ceilDiv(value: Long, divisor: Long): Long =
        if (value <= 0L) 0L else (value + divisor - 1L) / divisor

    private fun u8(value: Byte): Int = value.toInt() and 0xFF
    private fun le16(bytes: ByteArray, offset: Int): Int = u8(bytes[offset]) or (u8(bytes[offset + 1]) shl 8)
    private fun le32(bytes: ByteArray, offset: Int): Long =
        u8(bytes[offset]).toLong() or (u8(bytes[offset + 1]).toLong() shl 8) or
            (u8(bytes[offset + 2]).toLong() shl 16) or (u8(bytes[offset + 3]).toLong() shl 24)

    private fun putLe16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
    }

    private fun putLe32(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
        bytes[offset + 2] = (value ushr 16).toByte()
        bytes[offset + 3] = (value ushr 24).toByte()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(u8(it)) }
}
