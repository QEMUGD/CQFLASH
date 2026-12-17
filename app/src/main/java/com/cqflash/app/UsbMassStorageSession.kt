package com.cqflash.app

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

data class DiskCapacity(
    val lastLba: Long,
    val blockSize: Int
) {
    val totalBlocks: Long get() = lastLba + 1L
    val byteCount: Long get() = totalBlocks * blockSize
}

class UsbMassStorageSession private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val endpointIn: UsbEndpoint,
    private val endpointOut: UsbEndpoint
) : AutoCloseable {
    private var nextTag = 1
    private var currentBlockSize = 512

    companion object {
        fun open(manager: UsbManager, device: UsbDevice): UsbMassStorageSession {
            check(manager.hasPermission(device)) { "Android USB permission has not been granted." }

            var selected: UsbInterface? = null
            var selectedIn: UsbEndpoint? = null
            var selectedOut: UsbEndpoint? = null

            for (i in 0 until device.interfaceCount) {
                val candidate = device.getInterface(i)
                if (candidate.interfaceClass != UsbConstants.USB_CLASS_MASS_STORAGE ||
                    candidate.interfaceSubclass != 0x06 ||
                    candidate.interfaceProtocol != 0x50
                ) continue

                var input: UsbEndpoint? = null
                var output: UsbEndpoint? = null
                for (j in 0 until candidate.endpointCount) {
                    val endpoint = candidate.getEndpoint(j)
                    if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                    if (endpoint.direction == UsbConstants.USB_DIR_IN) input = endpoint
                    if (endpoint.direction == UsbConstants.USB_DIR_OUT) output = endpoint
                }
                if (input != null && output != null) {
                    selected = candidate
                    selectedIn = input
                    selectedOut = output
                    break
                }
            }

            val iface = selected ?: error("No USB Mass Storage Bulk-Only Transport interface was found.")
            val input = selectedIn ?: error("The USB reader has no bulk-IN endpoint.")
            val output = selectedOut ?: error("The USB reader has no bulk-OUT endpoint.")
            val connection = manager.openDevice(device) ?: error("Android could not open the USB reader.")

            try {
                check(connection.claimInterface(iface, true)) { "Could not claim the USB storage interface." }
                return UsbMassStorageSession(connection, iface, input, output)
            } catch (failure: Throwable) {
                connection.close()
                throw failure
            }
        }
    }

    fun readCapacity(): DiskCapacity {
        val cdb = ByteArray(10)
        cdb[0] = 0x25
        val response = scsiCommand(cdb, inputLength = 8)
        val buffer = ByteBuffer.wrap(response).order(ByteOrder.BIG_ENDIAN)
        val lastLba = buffer.int.toLong() and 0xFFFFFFFFL
        val blockSize = buffer.int
        check(lastLba != 0xFFFFFFFFL) { "This card is too large for the READ CAPACITY(10) command." }
        check(blockSize in 512..4096 && (blockSize and (blockSize - 1)) == 0) {
            "The reader reported an unsupported sector size: " + blockSize
        }
        currentBlockSize = blockSize
        return DiskCapacity(lastLba, blockSize)
    }

    fun writeRawImage(
        input: InputStream,
        imageSize: Long,
        capacity: DiskCapacity,
        onProgress: (Long, Long) -> Unit
    ) {
        require(currentBlockSize == capacity.blockSize) { "Card capacity changed. Read it again before writing." }
        require(currentBlockSize == 512) { "Raw image writing currently requires 512-byte card sectors." }
        require(imageSize > 0) { "The selected image is empty or its size could not be determined." }
        require(imageSize <= capacity.byteCount) {
            "The image is larger than the microSD card."
        }

        val bytesPerBlock = currentBlockSize
        val chunkSize = 32 * bytesPerBlock
        val buffer = ByteArray(chunkSize)
        var remaining = imageSize
        var lba = 0L
        var completed = 0L

        while (remaining > 0L) {
            val bytesToRead = min(chunkSize.toLong(), remaining).toInt()
            java.util.Arrays.fill(buffer, 0.toByte())
            readExactly(input, buffer, bytesToRead)
            val blocks = (bytesToRead + bytesPerBlock - 1) / bytesPerBlock
            val transfer = if (bytesToRead == buffer.size) buffer else buffer.copyOf(blocks * bytesPerBlock)

            writeBlocks(lba, transfer, blocks)
            val verified = readBlocks(lba, blocks)
            check(verified.contentEquals(transfer)) {
                "Write verification failed near sector " + lba + ". Stop and check the card."
            }

            val written = blocks.toLong() * bytesPerBlock
            lba += blocks
            remaining -= bytesToRead.toLong()
            completed += bytesToRead.toLong()
            onProgress(completed, imageSize)
        }
        synchronizeCache()
    }

    fun formatFat32(
        capacity: DiskCapacity,
        onProgress: (Long, Long) -> Unit
    ) {
        require(currentBlockSize == 512 && capacity.blockSize == 512) {
            "FAT32 formatting currently requires 512-byte sectors."
        }
        require(capacity.totalBlocks <= 0xFFFFFFFFL) {
            "This MBR/FAT32 formatter supports cards up to 2 TiB."
        }

        val startLba = 2048L
        val totalVolumeSectors = capacity.totalBlocks - startLba
        require(totalVolumeSectors > 131072L) { "The card is too small for this FAT32 layout." }

        val bytesPerSector = 512
        val sectorsPerCluster = 64L
        val reservedSectors = 32L
        val fatCount = 2L

        var fatSectors = 1L
        repeat(16) {
            val clusters = (totalVolumeSectors - reservedSectors - fatCount * fatSectors) / sectorsPerCluster
            val required = ceilDiv((clusters + 2L) * 4L, bytesPerSector.toLong())
            if (required == fatSectors) return@repeat
            fatSectors = required
        }

        val dataSectors = totalVolumeSectors - reservedSectors - fatCount * fatSectors
        val clusterCount = dataSectors / sectorsPerCluster
        check(clusterCount >= 65525L) { "The card is too small for a valid FAT32 volume." }
        check(fatSectors <= 0xFFFFFFFFL && totalVolumeSectors <= 0xFFFFFFFFL)

        val totalWork = 34L + 33L + fatCount * fatSectors + sectorsPerCluster
        var completed = 0L
        val zeroChunk = ByteArray(32 * bytesPerSector)

        // Remove stale MBR/GPT headers without touching the bulk of the user's card.
        writeBlocks(0L, zeroChunk.copyOf(34 * bytesPerSector), 34)
        completed += 34L
        onProgress(completed, totalWork)
        writeBlocks(capacity.totalBlocks - 33L, zeroChunk.copyOf(33 * bytesPerSector), 33)
        completed += 33L
        onProgress(completed, totalWork)

        val mbr = ByteArray(bytesPerSector)
        mbr[440] = 0x51
        mbr[441] = 0x46
        mbr[442] = 0x43
        mbr[443] = 0x48
        val entry = 446
        mbr[entry] = 0
        mbr[entry + 1] = 0xFE.toByte()
        mbr[entry + 2] = 0xFF.toByte()
        mbr[entry + 3] = 0xFF.toByte()
        mbr[entry + 4] = 0x0C
        mbr[entry + 5] = 0xFE.toByte()
        mbr[entry + 6] = 0xFF.toByte()
        mbr[entry + 7] = 0xFF.toByte()
        putLe32(mbr, entry + 8, startLba)
        putLe32(mbr, entry + 12, totalVolumeSectors)
        mbr[510] = 0x55
        mbr[511] = 0xAA.toByte()
        writeBlocks(0L, mbr, 1)

        val boot = ByteArray(bytesPerSector)
        boot[0] = 0xEB.toByte()
        boot[1] = 0x58
        boot[2] = 0x90.toByte()
        "MSWIN4.1".toByteArray(Charsets.US_ASCII).copyInto(boot, 3)
        putLe16(boot, 11, bytesPerSector)
        boot[13] = sectorsPerCluster.toByte()
        putLe16(boot, 14, reservedSectors.toInt())
        boot[16] = fatCount.toByte()
        putLe16(boot, 17, 0)
        putLe16(boot, 19, 0)
        boot[21] = 0xF8.toByte()
        putLe16(boot, 22, 0)
        putLe16(boot, 24, 63)
        putLe16(boot, 26, 255)
        putLe32(boot, 28, startLba)
        putLe32(boot, 32, totalVolumeSectors)
        putLe32(boot, 36, fatSectors)
        putLe16(boot, 40, 0)
        putLe16(boot, 42, 0)
        putLe32(boot, 44, 2)
        putLe16(boot, 48, 1)
        putLe16(boot, 50, 6)
        boot[64] = 0x80.toByte()
        boot[66] = 0x29
        putLe32(boot, 67, System.currentTimeMillis() and 0xFFFFFFFFL)
        "CQFLASH    ".toByteArray(Charsets.US_ASCII).copyInto(boot, 71)
        "FAT32   ".toByteArray(Charsets.US_ASCII).copyInto(boot, 82)
        boot[510] = 0x55
        boot[511] = 0xAA.toByte()
        writeBlocks(startLba, boot, 1)
        writeBlocks(startLba + 6L, boot, 1)

        val fsInfo = ByteArray(bytesPerSector)
        putLe32(fsInfo, 0, 0x41615252L)
        putLe32(fsInfo, 484, 0x61417272L)
        putLe32(fsInfo, 488, clusterCount - 1L)
        putLe32(fsInfo, 492, 3L)
        fsInfo[510] = 0x55
        fsInfo[511] = 0xAA.toByte()
        writeBlocks(startLba + 1L, fsInfo, 1)
        writeBlocks(startLba + 7L, fsInfo, 1)

        val fatStart = startLba + reservedSectors
        val fatBytes = ByteArray(32 * bytesPerSector)
        var fatIndex = 0L
        while (fatIndex < fatCount) {
            var writtenSectors = 0L
            while (writtenSectors < fatSectors) {
                val count = min(32L, fatSectors - writtenSectors).toInt()
                val blockData = if (writtenSectors == 0L) {
                    ByteArray(count * bytesPerSector).also {
                        fatBytes.copyInto(it, endIndex = min(fatBytes.size, it.size))
                        it[0] = 0xF8.toByte()
                        it[1] = 0xFF.toByte()
                        it[2] = 0xFF.toByte()
                        it[3] = 0x0F
                        for (offset in intArrayOf(4, 8)) {
                            it[offset] = 0xFF.toByte()
                            it[offset + 1] = 0xFF.toByte()
                            it[offset + 2] = 0xFF.toByte()
                            it[offset + 3] = 0x0F
                        }
                    }
                } else {
                    ByteArray(count * bytesPerSector)
                }
                writeBlocks(fatStart + fatIndex * fatSectors + writtenSectors, blockData, count)
                writtenSectors += count
                completed += count
                onProgress(completed, totalWork)
            }
            fatIndex++
        }

        val rootDirectoryStart = startLba + reservedSectors + fatCount * fatSectors
        writeBlocks(rootDirectoryStart, ByteArray(sectorsPerCluster.toInt() * bytesPerSector), sectorsPerCluster.toInt())
        completed += sectorsPerCluster
        onProgress(completed, totalWork)

        synchronizeCache()
        check(readBlocks(0L, 1).contentEquals(mbr)) { "MBR verification failed." }
        check(readBlocks(startLba, 1).contentEquals(boot)) { "FAT32 boot-sector verification failed." }
    }

    private fun synchronizeCache() {
        val cdb = ByteArray(10)
        cdb[0] = 0x35
        scsiCommand(cdb)
    }

    private fun readBlocks(lba: Long, count: Int): ByteArray {
        require(count in 1..0xFFFF)
        val cdb = ByteArray(10)
        cdb[0] = 0x28
        putBe32(cdb, 2, lba)
        putBe16(cdb, 7, count)
        return scsiCommand(cdb, inputLength = count * currentBlockSize)
    }

    private fun writeBlocks(lba: Long, data: ByteArray, count: Int) {
        require(count in 1..0xFFFF)
        require(data.size == count * currentBlockSize)
        val cdb = ByteArray(10)
        cdb[0] = 0x2A
        putBe32(cdb, 2, lba)
        putBe16(cdb, 7, count)
        scsiCommand(cdb, outputData = data)
    }

    private fun scsiCommand(
        cdb: ByteArray,
        inputLength: Int = 0,
        outputData: ByteArray? = null
    ): ByteArray {
        require(cdb.size in 1..16)
        require(inputLength == 0 || outputData == null)

        val transferLength = if (inputLength > 0) inputLength else (outputData?.size ?: 0)
        val tag = nextTag++
        val cbw = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN)
        cbw.putInt(0x43425355)
        cbw.putInt(tag)
        cbw.putInt(transferLength)
        cbw.put(if (inputLength > 0) 0x80.toByte() else 0x00.toByte())
        cbw.put(0)
        cbw.put(cdb.size.toByte())
        val paddedCdb = ByteArray(16)
        cdb.copyInto(paddedCdb)
        cbw.put(paddedCdb)

        transferOut(cbw.array())
        val response = if (inputLength > 0) transferIn(inputLength) else ByteArray(0)
        if (outputData != null) transferOut(outputData)

        val csw = transferIn(13)
        val status = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN)
        check(status.int == 0x53425355) { "USB storage returned an invalid command status." }
        check(status.int == tag) { "USB storage command tag did not match." }
        status.int // residue
        check(status.get().toInt() == 0) { "The microSD reader reported a SCSI command failure." }
        return response
    }

    private fun transferOut(data: ByteArray) {
        transferOut(data, 0, data.size)
    }

    private fun transferOut(data: ByteArray, start: Int, length: Int) {
        var offset = 0
        while (offset < length) {
            val amount = min(16 * 1024, length - offset)
            val sent = connection.bulkTransfer(endpointOut, data, start + offset, amount, 15000)
            check(sent > 0) { "USB write transfer stopped or timed out." }
            offset += sent
        }
    }

    private fun transferIn(length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val amount = min(16 * 1024, length - offset)
            val received = connection.bulkTransfer(endpointIn, result, offset, amount, 15000)
            check(received > 0) { "USB read transfer stopped or timed out." }
            offset += received
        }
        return result
    }

    private fun readExactly(input: InputStream, buffer: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val count = input.read(buffer, offset, length - offset)
            if (count < 0) throw IllegalStateException("The selected image ended unexpectedly.")
            if (count == 0) continue
            offset += count
        }
    }

    override fun close() {
        try {
            connection.releaseInterface(usbInterface)
        } finally {
            connection.close()
        }
    }

    private fun putBe32(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }

    private fun putBe16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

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

    private fun ceilDiv(value: Long, divisor: Long): Long =
        (value + divisor - 1L) / divisor
}
