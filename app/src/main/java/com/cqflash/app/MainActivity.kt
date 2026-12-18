package com.cqflash.app

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min

class MainActivity : Activity() {
    private val pickImageRequest = 1001
    private val createModifiedIsoRequest = 1002
    private val pickDriverPackageRequest = 1003
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var selectedImage: Uri? = null
    private var selectedImageName = "No image selected"
    private var selectedImageSize = -1L
    private var pendingIsoLabel = ""
    private var detectedDevices: List<UsbDevice> = emptyList()
    private var diskCapacity: DiskCapacity? = null
    private var capacityDeviceId: Int? = null
    private var busy = false

    private lateinit var imageStatus: TextView
    private lateinit var usbStatus: TextView
    private lateinit var capacityStatus: TextView
    private lateinit var operationStatus: TextView
    private lateinit var compatibility: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var devicePicker: Spinner
    private lateinit var osPicker: Spinner
    private lateinit var targetPicker: Spinner
    private lateinit var writeButton: Button
    private lateinit var flashAvailability: TextView
    private lateinit var formatButton: Button
    private lateinit var bootloaderButton: Button
    private lateinit var windows7InstallerButton: Button
    private lateinit var modifyButton: Button
    private lateinit var refreshButton: Button
    private lateinit var readCapacityButton: Button

    private val systems = listOf(
        "Windows 3.1 / DOS-based setup",
        "Windows 95 / 98 / ME",
        "Windows 2000 / XP",
        "Windows Vista",
        "Windows 7",
        "Windows 8 / 8.1",
        "Windows 10",
        "Linux (Ubuntu, Mint, Debian, Fedora, etc.)",
        "Android-x86",
        "FreeBSD",
        "Other ISO / disk image"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshUsbStatus()
        updateCompatibility()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFECE9D8.toInt())
        }

        val titleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF3A93FF.toInt(), 0xFF0053CE.toInt(), 0xFF003A9C.toInt())
            )
            setPadding(dp(10), dp(5), dp(5), dp(5))
        }
        val title = TextView(this).apply {
            text = "CQFLASH"
            textSize = 19f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
        titleBar.addView(title, LinearLayout.LayoutParams(0, dp(36), 1f))

        val closeButton = TextView(this).apply {
            text = "X"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            background = xpCloseBackground()
            contentDescription = "Close CQFLASH"
            setOnClickListener {
                if (busy) {
                    Toast.makeText(this@MainActivity, "Please wait for the current card operation to finish.", Toast.LENGTH_LONG).show()
                } else {
                    finish()
                }
            }
        }
        titleBar.addView(closeButton, LinearLayout.LayoutParams(dp(42), dp(32)))
        root.addView(titleBar, matchWrap())

        val subtitle = TextView(this).apply {
            text = "USB IMAGE & CARD TOOL  •  v0.4.1"
            textSize = 12f
            setTextColor(0xFF24436C.toInt())
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFFDCEBFA.toInt(), 0xFFC1D8F1.toInt())
            ).apply { setStroke(dp(1), 0xFF7F9DB9.toInt()) }
        }
        root.addView(subtitle, matchWrap())

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(18))
        }

        content.addView(sectionTitle("1. Operating system"))
        osPicker = Spinner(this).also { spinner ->
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, systems)
            spinner.background = xpControlBackground()
            spinner.onItemSelectedListener = selectionListener { updateCompatibility() }
        }
        content.addView(osPicker, matchWrap())

        content.addView(sectionTitle("2. ISO / image file"))
        content.addView(xpButton("SELECT ISO / IMG FILE") { openImagePicker() }, matchWrap())
        val linkInput = EditText(this).apply {
            hint = "Paste HTTPS ISO link (direct link or Archive.org item)"
            setSingleLine(true)
            textSize = 13f
            background = xpControlBackground()
            setPadding(dp(9), dp(8), dp(9), dp(8))
        }
        content.addView(linkInput, matchWrap())
        content.addView(xpButton("DOWNLOAD ISO FROM LINK") { downloadIsoFromLink(linkInput.text.toString()) }, matchWrap())
        content.addView(bodyText("Supports direct HTTPS .iso links and Archive.org item pages. Other websites must provide a direct ISO download link. Downloads are saved privately on this device; check the source and file before flashing."))
        imageStatus = bodyText(selectedImageName)
        content.addView(imageStatus)
        modifyButton = xpButton("MODIFY ISO VOLUME LABEL") { showModifyIsoDialog() }
        modifyButton.isEnabled = false
        content.addView(modifyButton, matchWrap())
        content.addView(xpButton("VIEW TRUSTED DRIVER SOURCES") { showDriverCatalog() }, matchWrap())
        content.addView(xpButton("INSPECT ISO BOOT / BETA STATUS") { inspectSelectedIso() }, matchWrap())
        content.addView(xpButton("EXTRACT WINDOWS 7 BOOT FILES") { extractWindows7BootFiles() }, matchWrap())
        content.addView(xpButton("IMPORT DRIVER INF / ZIP") { openDriverPackagePicker() }, matchWrap())
        content.addView(bodyText("ISO modification creates a NEW copy and changes its ISO9660 volume label. It does not change Windows boot files or make an incompatible ISO bootable."))

        content.addView(sectionTitle("3. Target computer"))
        targetPicker = Spinner(this)
        targetPicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf(
            "HP Compaq Presario CQ71 — Legacy BIOS",
            "Lenovo ThinkPad T410 — Legacy BIOS",
            "Other / inspect image compatibility"
        ))
        targetPicker.background = xpControlBackground()
        targetPicker.onItemSelectedListener = selectionListener { updateCompatibility() }
        content.addView(targetPicker, matchWrap())

        content.addView(sectionTitle("4. USB / microSD reader"))
        devicePicker = Spinner(this).apply { background = xpControlBackground() }
        devicePicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                diskCapacity = null
                capacityDeviceId = null
                capacityStatus.text = "Card capacity has not been read for this device."
                updateActionButtons()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        content.addView(devicePicker, matchWrap())
        usbStatus = bodyText("Checking for USB storage readers…")
        content.addView(usbStatus)
        refreshButton = xpButton("REFRESH USB DETECTION") { refreshUsbStatus() }
        content.addView(refreshButton, matchWrap())
        content.addView(xpButton("REQUEST USB ACCESS") { requestUsbAccess() }, matchWrap())
        readCapacityButton = xpButton("READ MICROSD CAPACITY") { readCardCapacity() }
        content.addView(readCapacityButton, matchWrap())
        capacityStatus = bodyText("Card capacity has not been read yet.")
        content.addView(capacityStatus)

        content.addView(sectionTitle("5. Format or write"))
        content.addView(bodyText("Formatting and raw writing erase or replace data on the selected card. Always check the device name and capacity before confirming."))
        formatButton = xpButton("FORMAT CARD AS FAT32") { confirmFormat() }
        content.addView(formatButton, matchWrap())
        bootloaderButton = xpButton("INSTALL LEGACY BIOS BOOTLOADER") { confirmBootloaderInstall() }
        content.addView(bootloaderButton, matchWrap())
        content.addView(bodyText("Installs GRUB4DOS MBR boot code and its GRLDR + MENU.LST files on a FAT32 card."))
        windows7InstallerButton = xpButton("CREATE WINDOWS 7 INSTALLER USB") { confirmCreateWindows7Installer() }
        content.addView(windows7InstallerButton, matchWrap())
        content.addView(bodyText("Builds the full Windows 7 setup folder tree from the selected ISO, formats the card as FAT32, installs Legacy BIOS boot code, and verifies copied data. The selected card will be erased."))
        writeButton = xpButton("FLASH IMAGE TO CARD") { confirmRawWrite() }
        content.addView(writeButton, matchWrap())
        flashAvailability = bodyText("Checking flash availability…").apply {
            background = xpInfoBackground()
            setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        content.addView(flashAvailability, matchWrap())
        compatibility = bodyText("")
        compatibility.background = xpInfoBackground()
        compatibility.setPadding(dp(10), dp(10), dp(10), dp(10))
        content.addView(compatibility)

        content.addView(sectionTitle("6. Operation progress"))
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressDrawable = xpProgressDrawable()
        }
        content.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(22)))
        operationStatus = bodyText("Ready.")
        content.addView(operationStatus)

        content.addView(TextView(this).apply {
            text = "CQFLASH • Free • No ads • No tokens"
            textSize = 11f
            setTextColor(0xFF526477.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(4))
        })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
        updateActionButtons()
    }

    private fun updateCompatibility() {
        if (!::compatibility.isInitialized || !::osPicker.isInitialized) return
        val os = systems.getOrNull(osPicker.selectedItemPosition) ?: return
        val osNote = when {
            os.startsWith("Windows 3.1") || os.startsWith("Windows 95") ->
                "Older Windows setup usually needs DOS boot media, floppy images, or multiple setup disks. Windows raw writing is disabled."
            os.startsWith("Windows 7") ->
                "Use CREATE WINDOWS 7 INSTALLER USB for a file-based Legacy BIOS installer. Other Windows setup versions still need their own installer writer; do not raw-flash a normal Windows ISO."
            os.startsWith("Windows 2000") || os.startsWith("Windows XP") ||
                os.startsWith("Windows Vista") || os.startsWith("Windows 8") ||
                os.startsWith("Windows 10") ->
                "A normal Windows setup ISO is not a raw disk image. Its OS-specific installer layout is not yet implemented in CQFLASH."
            os.startsWith("Linux") || os.startsWith("FreeBSD") || os.startsWith("Android-x86") ->
                "Many Linux, FreeBSD and Android-x86 images are hybrid disk images and can be raw-written. Check the exact image before writing."
            else -> "Image layouts vary. Raw writing is available for this profile, but only use an image designed to be written directly to a disk."
        }
        val target = if (::targetPicker.isInitialized) {
            targetPicker.selectedItem?.toString() ?: "Unknown target"
        } else "Target not selected"
        val targetNote = when {
            target.contains("CQ71") -> "Target: CQ71 Legacy BIOS. The image must support BIOS/CSM boot."
            target.contains("T410") -> "Target: ThinkPad T410 Legacy BIOS. The image must support BIOS/CSM boot."
            else -> "Target: Other. Check its firmware mode and boot requirements."
        }
        compatibility.text = osNote + "\n\n" + targetNote
        updateActionButtons()
    }

    private fun openImagePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickImageRequest)
    }

    private fun downloadIsoFromLink(rawLink: String) {
        val link = rawLink.trim()
        if (link.isEmpty()) {
            Toast.makeText(this, "Paste an ISO link first.", Toast.LENGTH_SHORT).show()
            return
        }
        val parsed = try { Uri.parse(link) } catch (_: Exception) { null }
        if (parsed?.scheme != "https" || parsed.host.isNullOrBlank()) {
            showError(IllegalArgumentException("Use a complete HTTPS link starting with https://"))
            return
        }
        setBusy(true, "Preparing ISO download…")
        progressBar.isIndeterminate = true
        ioExecutor.execute {
            try {
                val destinationDir = File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "CQFLASH-ISOs")
                val downloaded = IsoLinkDownloader.download(link, destinationDir) { done, total ->
                    runOnUiThread {
                        progressBar.isIndeterminate = total <= 0L
                        if (total > 0L) progressBar.progress = ((done * 100L) / total).toInt().coerceIn(0, 100)
                        operationStatus.text = if (total > 0L) "Downloading ISO — " + formatBytes(done) + " / " + formatBytes(total)
                            else "Downloading ISO — " + formatBytes(done)
                    }
                }
                runOnUiThread {
                    selectedImage = Uri.fromFile(downloaded)
                    selectedImageName = downloaded.name
                    selectedImageSize = downloaded.length()
                    imageStatus.text = "Downloaded: " + selectedImageName + "\n" + formatBytes(selectedImageSize)
                    modifyButton.isEnabled = true
                    setBusy(false, "ISO downloaded and checked. Ready for inspection.")
                    updateActionButtons()
                    Toast.makeText(this, "ISO download complete.", Toast.LENGTH_LONG).show()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    setBusy(false, "ISO download failed.")
                    showError(failure)
                }
            }
        }
    }

    private fun inspectSelectedIso() {
        val source = selectedImage ?: run {
            Toast.makeText(this, "Select an ISO first.", Toast.LENGTH_SHORT).show()
            return
        }
        setBusy(true, "Inspecting ISO boot metadata…")
        ioExecutor.execute {
            try {
                val report = IsoInspector.inspect(contentResolver, source)
                runOnUiThread {
                    setBusy(false, "ISO inspection finished. No files were changed.")
                    val message = buildString {
                        append("ISO9660 PVD: ").append(if (report.hasPrimaryVolumeDescriptor) "found" else "not found")
                        append("\nEl Torito boot record: ").append(if (report.hasElToritoBootRecord) "found" else "not found")
                        report.bootCatalogLba?.let { append("\nBoot catalog LBA: ").append(it) }
                        append("\nCatalog checksum: ").append(
                            report.bootCatalogChecksumValid?.let { if (it) "valid" else "invalid / unrecognized" } ?: "not checked"
                        )
                        append("\nBIOS x86 boot entry: ").append(if (report.biosBootEntryFound) "found" else "not found")
                        report.bootImageLba?.let { append("\nBoot image LBA: ").append(it) }
                        report.notes.forEach { append("\n\n").append(it) }
                        if (report.betaExpiryHints.isNotEmpty()) {
                            append("\n\nPossible beta expiration clues (text matches only):")
                            report.betaExpiryHints.forEach { append("\n• ").append(it) }
                        } else append("\n\nNo obvious beta-expiration strings found in the first 64 MiB. This is not proof that no timebomb exists.")
                        append("\n\nThis inspection does not rebuild or repair the ISO.")
                    }
                    AlertDialog.Builder(this).setTitle("ISO inspection").setMessage(message).setPositiveButton("OK", null).show()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    setBusy(false, "ISO inspection failed.")
                    showError(failure)
                }
            }
        }
    }


    private fun extractWindows7BootFiles() {
        val source = selectedImage ?: run {
            Toast.makeText(this, "Select a Windows 7 ISO first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!systems.getOrNull(osPicker.selectedItemPosition).orEmpty().startsWith("Windows 7")) {
            Toast.makeText(this, "Select Windows 7 in the operating-system list first.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Extract Windows 7 boot files?")
            .setMessage("CQFLASH will extract the original bootmgr, Boot/BCD, Boot/boot.sdi and sources/boot.wim from the selected ISO into its private app folder. This does not erase or write to the microSD card yet.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("EXTRACT") { _, _ ->
                setBusy(true, "Extracting Windows 7 boot files…")
                progressBar.isIndeterminate = true
                ioExecutor.execute {
                    try {
                        val destination = File(filesDir, "windows7-boot-files")
                        val files = Windows7BootFiles.extract(contentResolver, source, destination)
                        runOnUiThread {
                            progressBar.isIndeterminate = false
                            setBusy(false, "Windows 7 boot files extracted and checked.")
                            val report = files.joinToString("\n") { it.relativeTo(destination).path + " — " + formatBytes(it.length()) }
                            AlertDialog.Builder(this)
                                .setTitle("Boot files extracted")
                                .setMessage(report + "\n\nSaved in CQFLASH's private storage. The next step is copying the full Windows 7 setup tree and installing compatible BIOS boot code on the card.")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    } catch (failure: Exception) {
                        runOnUiThread {
                            setBusy(false, "Windows 7 boot-file extraction failed.")
                            showError(failure)
                        }
                    }
                }
            }
            .show()
    }

    private fun openDriverPackagePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickDriverPackageRequest)
    }

    private fun inspectDriverPackage(uri: Uri) {
        val name = queryDisplayName(uri) ?: "driver package"
        setBusy(true, "Inspecting driver INF files…")
        ioExecutor.execute {
            try {
                val report = DriverInfInspector.inspect(contentResolver, uri, name)
                runOnUiThread {
                    setBusy(false, "Driver package inspection finished.")
                    val message = buildString {
                        append("INF files found: ").append(report.infFiles)
                        append("\n\nKnown hardware IDs matched:")
                        if (report.matchedHardwareIds.isEmpty()) append("\nNone")
                        else report.matchedHardwareIds.forEach { append("\n• ").append(it) }
                        if (report.declaredModels.isNotEmpty()) {
                            append("\n\nPossible model declarations:")
                            report.declaredModels.forEach { append("\n").append(it.take(180)) }
                        }
                        append("\n\nArchitecture section clues: ")
                            .append(report.architectureSections.ifEmpty { listOf("not detected") }.joinToString(", "))
                        append("\nWindows version section clues: ")
                            .append(report.osInstallSections.ifEmpty { listOf("not detected") }.joinToString(", "))
                        append("\n\nDriver payload files (.SYS/.CAT/.DLL):")
                        if (report.payloadFiles.isEmpty()) append("\nNone found in ZIP")
                        else report.payloadFiles.forEach { append("\n• ").append(it.take(140)) }
                        append("\n\nWarnings:")
                        report.warnings.forEach { append("\n• ").append(it) }
                        append("\n\nNo driver files have been added to the ISO yet.")
                    }
                    AlertDialog.Builder(this).setTitle("Driver package report").setMessage(message).setPositiveButton("OK", null).show()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    setBusy(false, "Driver inspection failed.")
                    showError(failure)
                }
            }
        }
    }

    private fun showDriverCatalog() {
        val entries = DriverCatalog.sources
        val labels = entries.map { entry ->
            entry.device + " — " + entry.target + "\n" +
                entry.operatingSystems + "\n" + entry.sourceName + "\n" + entry.status
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Trusted driver sources")
            .setItems(labels) { _, which ->
                val entry = entries[which]
                AlertDialog.Builder(this)
                    .setTitle(entry.device)
                    .setMessage(
                        "Target: " + entry.target +
                            "\nWindows: " + entry.operatingSystems +
                            "\nHardware IDs: " + entry.hardwareIds +
                            "\nStatus: " + entry.status +
                            "\n\nOnly the official source page will be opened. CQFLASH has not downloaded or integrated this driver yet."
                    )
                    .setNegativeButton("CLOSE", null)
                    .setPositiveButton("OPEN OFFICIAL SOURCE") { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(entry.url)))
                    }
                    .show()
            }
            .setNegativeButton("CLOSE", null)
            .setMessage("Curated manufacturer / Microsoft references only. No DriverPack.io, driver bundles or third-party download mirrors. A source listing is not proof that a driver is compatible; CQFLASH must inspect the INF and package before integration.")
            .show()
    }

    private fun showModifyIsoDialog() {
        val source = selectedImage ?: return
        val input = EditText(this).apply {
            hint = "Example: CQ71_SETUP"
            isSingleLine = true
            setText("CQFLASH")
        }
        AlertDialog.Builder(this)
            .setTitle("Modify ISO volume label")
            .setMessage("This creates a separate ISO copy and changes only its ISO9660 volume label. Original file stays unchanged.")
            .setView(input)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("SAVE MODIFIED COPY", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val label = input.text.toString().trim().uppercase(Locale.US).replace(' ', '_')
                        if (!label.matches(Regex("[A-Z0-9_]{1,32}"))) {
                            input.error = "Use 1–32 letters, numbers or underscores."
                            return@setOnClickListener
                        }
                        pendingIsoLabel = label
                        val originalName = selectedImageName.substringBeforeLast('.', selectedImageName)
                        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/octet-stream"
                            putExtra(Intent.EXTRA_TITLE, originalName + "-modified.iso")
                        }
                        dialog.dismiss()
                        startActivityForResult(intent, createModifiedIsoRequest)
                    }
                }
            }.show()
    }

    private fun modifyIsoVolumeLabel(source: Uri, destination: Uri, label: String) {
        val input = contentResolver.openInputStream(source) ?: error("Could not open the selected ISO.")
        input.use { sourceStream ->
            val header = ByteArray(64 * 2048)
            var headerLength = 0
            while (headerLength < header.size) {
                val count = sourceStream.read(header, headerLength, header.size - headerLength)
                if (count < 0) break
                if (count > 0) headerLength += count
            }

            var descriptorOffset = -1
            for (sector in 16 until 64) {
                val offset = sector * 2048
                if (offset + 72 <= headerLength &&
                    header[offset].toInt() == 1 &&
                    String(header, offset + 1, 5, StandardCharsets.US_ASCII) == "CD001" &&
                    header[offset + 6].toInt() == 1
                ) {
                    descriptorOffset = offset
                    break
                }
            }
            check(descriptorOffset >= 0) { "No ISO9660 primary volume descriptor was found. This image format cannot be modified by the label editor." }

            val labelBytes = label.toByteArray(StandardCharsets.US_ASCII)
            java.util.Arrays.fill(header, descriptorOffset + 40, descriptorOffset + 72, 0x20.toByte())
            labelBytes.copyInto(header, descriptorOffset + 40)

            val output = contentResolver.openOutputStream(destination, "w")
                ?: error("Could not create the modified ISO file.")
            output.use { destinationStream ->
                destinationStream.write(header, 0, headerLength)
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = sourceStream.read(buffer)
                    if (count < 0) break
                    if (count > 0) destinationStream.write(buffer, 0, count)
                }
                destinationStream.flush()
            }
        }
    }

    @Deprecated("Retained for broad Android version compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return

        when (requestCode) {
            pickImageRequest -> {
                selectedImage = uri
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: SecurityException) { }
                selectedImageName = queryDisplayName(uri) ?: uri.lastPathSegment ?: "Selected image"
                selectedImageSize = getUriLength(uri)
                imageStatus.text = if (selectedImageSize > 0L) {
                    "Selected: " + selectedImageName + "\n" + formatBytes(selectedImageSize)
                } else {
                    "Selected: " + selectedImageName + "\nFile size could not be read yet."
                }
                modifyButton.isEnabled = true
                updateActionButtons()
            }
            pickDriverPackageRequest -> inspectDriverPackage(uri)
            createModifiedIsoRequest -> {
                val source = selectedImage ?: return
                val label = pendingIsoLabel
                setBusy(true, "Creating a modified ISO copy…")
                ioExecutor.execute {
                    try {
                        modifyIsoVolumeLabel(source, uri, label)
                        val newSize = getUriLength(uri)
                        runOnUiThread {
                            selectedImage = uri
                            selectedImageName = queryDisplayName(uri) ?: "Modified ISO"
                            selectedImageSize = newSize
                            imageStatus.text = "Modified copy: " + selectedImageName + "\nVolume label: " + label
                            setBusy(false, "ISO copy created. Original file was not changed.")
                            modifyButton.isEnabled = true
                            updateActionButtons()
                        }
                    } catch (failure: Exception) {
                        runOnUiThread {
                            setBusy(false, "ISO modification failed.")
                            showError(failure)
                        }
                    }
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) return cursor.getString(index)
                }
            }
        return null
    }

    private fun getUriLength(uri: Uri): Long {
        try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                if (descriptor.length > 0L) return descriptor.length
                val stat = descriptor.parcelFileDescriptor.statSize
                if (stat > 0L) return stat
            }
        } catch (_: Exception) { }
        return -1L
    }

    private fun refreshUsbStatus() {
        if (!::usbStatus.isInitialized) return
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        detectedDevices = manager.deviceList.values.filter { device ->
            (0 until device.interfaceCount).any {
                device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE
            }
        }

        val labels = detectedDevices.map { device ->
            val name = device.productName ?: device.deviceName
            String.format(Locale.US, "%s  (VID %04X / PID %04X)", name, device.vendorId, device.productId)
        }
        devicePicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        val allDevices = manager.deviceList.values
        val readerCount = detectedDevices.size
        usbStatus.text = if (readerCount == 0) {
            "No USB Mass Storage reader found. Connect the Kingston reader through USB-C OTG and insert the microSD card."
        } else {
            val lines = detectedDevices.map { device ->
                val isKingston = device.vendorId == 0x0951 ||
                    device.manufacturerName?.contains("Kingston", ignoreCase = true) == true ||
                    device.productName?.contains("Kingston", ignoreCase = true) == true
                val interfaces = (0 until device.interfaceCount)
                    .map { device.getInterface(it) }
                    .filter { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
                val transport = interfaces.any { it.interfaceSubclass == 0x06 && it.interfaceProtocol == 0x50 }
                (if (isKingston) "Kingston reader detected" else "USB storage reader detected") +
                    "\n" + (device.productName ?: device.deviceName) +
                    "\nMass Storage: yes • Bulk-Only Transport: " + if (transport) "yes" else "not confirmed" +
                    "\nAndroid permission: " + if (manager.hasPermission(device)) "granted" else "not granted"
            }
            lines.joinToString("\n\n")
        }
        if (allDevices.isEmpty()) diskCapacity = null
        updateActionButtons()
    }

    private fun requestUsbAccess() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (detectedDevices.isEmpty()) {
            Toast.makeText(this, "Connect the Kingston reader and tap refresh first.", Toast.LENGTH_SHORT).show()
            return
        }
        var requested = false
        detectedDevices.filterNot { manager.hasPermission(it) }.forEach { device ->
            val permissionIntent = PendingIntent.getBroadcast(
                this,
                device.deviceId,
                Intent("com.cqflash.app.USB_PERMISSION").setPackage(packageName),
                if (Build.VERSION.SDK_INT >= 31) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
            )
            manager.requestPermission(device, permissionIntent)
            requested = true
        }
        if (requested) {
            Toast.makeText(this, "Approve Android's USB access prompt, then refresh.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "USB access is already granted.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun selectedUsbDevice(): UsbDevice? =
        detectedDevices.getOrNull(if (::devicePicker.isInitialized) devicePicker.selectedItemPosition else -1)

    private fun readCardCapacity() {
        val device = selectedUsbDevice() ?: run {
            Toast.makeText(this, "No USB storage reader selected.", Toast.LENGTH_SHORT).show()
            return
        }
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (!manager.hasPermission(device)) {
            requestUsbAccess()
            return
        }
        setBusy(true, "Reading microSD capacity…")
        ioExecutor.execute {
            try {
                val capacity = UsbMassStorageSession.open(manager, device).use { it.readCapacity() }
                runOnUiThread {
                    diskCapacity = capacity
                    capacityDeviceId = device.deviceId
                    capacityStatus.text = formatBytes(capacity.byteCount) + " • " +
                        capacity.totalBlocks + " sectors • " + capacity.blockSize + " bytes/sector"
                    setBusy(false, "Card capacity read successfully.")
                    updateActionButtons()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    setBusy(false, "Could not read the card capacity.")
                    showError(failure)
                    refreshUsbStatus()
                }
            }
        }
    }

    private fun confirmFormat() {
        val device = selectedUsbDevice() ?: return
        val capacity = checkedCapacityForSelectedDevice() ?: return
        AlertDialog.Builder(this)
            .setTitle("Format microSD as FAT32?")
            .setMessage(
                "THIS ERASES THE SELECTED CARD.\n\nDevice: " + (device.productName ?: device.deviceName) +
                    "\nCapacity: " + formatBytes(capacity.byteCount) +
                    "\nLayout: MBR • one FAT32 partition • Legacy BIOS friendly\n\nThe card's files and partition layout will be replaced."
            )
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("ERASE AND FORMAT", { _, _ ->
                runDiskOperation("Formatting FAT32…") { session, actualCapacity ->
                    session.formatFat32(actualCapacity) { done, total ->
                        publishProgress(done, total, "Formatting FAT32")
                    }
                }
            })
            .show()
    }

    private fun confirmBootloaderInstall() {
        val device = selectedUsbDevice() ?: return
        val capacity = checkedCapacityForSelectedDevice() ?: return
        AlertDialog.Builder(this)
            .setTitle("Install Legacy BIOS bootloader?")
            .setMessage(
                "Device: " + (device.productName ?: device.deviceName) +
                    "\nCapacity: " + formatBytes(capacity.byteCount) +
                    "\n\nCQFLASH will add GRLDR and MENU.LST to the first FAT32 partition and replace the MBR boot-code area with GRUB4DOS. The partition table and existing files are preserved, but any previous MBR bootloader is replaced. Back up important files first.\n\nThis creates a GRUB4DOS boot menu. It does not automatically make a Windows XP/2000 ISO into a USB installer."
            )
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("INSTALL BOOTLOADER") { _, _ ->
                runDiskOperation("Installing GRUB4DOS…") { session, actualCapacity ->
                    val mbrCode = assets.open("boot/grub4dos/grldr.mbr").use { it.readBytes() }
                    val grldr = assets.open("boot/grub4dos/grldr").use { it.readBytes() }
                    val menu = assets.open("boot/grub4dos/menu.lst").use { it.readBytes() }
                    session.installGrub4DosBootloader(mbrCode, grldr, menu, actualCapacity) { message ->
                        runOnUiThread { operationStatus.text = message }
                    }
                }
            }
            .show()
    }

    private fun confirmRawWrite() {
        if (!isRawWriteAllowedForSelectedOs()) {
            Toast.makeText(this, "Raw writing is disabled for Windows installer profiles. Windows installer USB creation is not implemented yet.", Toast.LENGTH_LONG).show()
            return
        }
        val device = selectedUsbDevice() ?: return
        val capacity = checkedCapacityForSelectedDevice() ?: return
        val source = selectedImage
        if (source == null || selectedImageSize <= 0L) {
            Toast.makeText(this, "Select an image with a readable file size first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedImageSize > capacity.byteCount) {
            showError(IllegalArgumentException("The selected image is larger than the microSD card."))
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Write image to microSD?")
            .setMessage(
                "THIS REPLACES THE CARD'S PARTITION TABLE AND DATA.\n\nDevice: " + (device.productName ?: device.deviceName) +
                    "\nCard: " + formatBytes(capacity.byteCount) +
                    "\nImage: " + selectedImageName + " (" + formatBytes(selectedImageSize) + ")" +
                    "\n\nWindows warning: a normal Windows setup ISO is not usually a raw disk image. Flashing it may complete but the card may not boot. Modifying its volume label does not fix its boot structure."
            )
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("WRITE AND VERIFY", { _, _ ->
                runDiskOperation("Writing image…") { session, actualCapacity ->
                    val input = contentResolver.openInputStream(source)
                        ?: error("Could not open the selected image.")
                    input.use { stream ->
                        session.writeRawImage(stream, selectedImageSize, actualCapacity) { done, total ->
                            publishProgress(done, total, "Writing and verifying image")
                        }
                    }
                }
            })
            .show()
    }

    private fun confirmCreateWindows7Installer() {
        val os = systems.getOrNull(osPicker.selectedItemPosition).orEmpty()
        if (!os.startsWith("Windows 7")) {
            Toast.makeText(this, "Select Windows 7 first.", Toast.LENGTH_SHORT).show()
            return
        }
        val source = selectedImage ?: run {
            Toast.makeText(this, "Select a Windows 7 ISO first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedImageSize <= 0L) {
            Toast.makeText(this, "The ISO file size could not be read.", Toast.LENGTH_LONG).show()
            return
        }
        val device = selectedUsbDevice() ?: return
        val capacity = checkedCapacityForSelectedDevice() ?: return
        AlertDialog.Builder(this)
            .setTitle("Create Windows 7 installer USB?")
            .setMessage(
                "THIS ERASES THE SELECTED CARD.\n\n" +
                    "Device: " + (device.productName ?: device.deviceName) +
                    "\nCard: " + formatBytes(capacity.byteCount) +
                    "\nISO: " + selectedImageName + " (" + formatBytes(selectedImageSize) + ")" +
                    "\n\nCQFLASH will copy the complete Windows 7 setup tree, create a FAT32 MBR partition, add GRUB4DOS Legacy BIOS boot code, and verify written data. Use a standard Windows 7 ISO with bootmgr, BCD, boot.sdi, boot.wim and install.wim. Keep the card connected until CQFLASH says it is complete."
            )
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("ERASE CARD & CREATE") { _, _ ->
                startWindows7InstallerWrite(source, selectedImageSize, device, capacity)
            }
            .show()
    }

    private fun startWindows7InstallerWrite(
        source: Uri,
        reportedSize: Long,
        device: UsbDevice,
        expectedCapacity: DiskCapacity
    ) {
        setBusy(true, "Preparing Windows 7 ISO…")
        progressBar.isIndeterminate = true
        progressBar.progress = 0
        ioExecutor.execute {
            var prepared: PreparedWindows7Iso? = null
            try {
                val image = Windows7InstallerImage.prepare(
                    contentResolver, source, cacheDir, reportedSize
                ) { copied, total ->
                    runOnUiThread {
                        progressBar.isIndeterminate = total <= 0L
                        if (total > 0L) progressBar.progress =
                            ((copied * 10L) / total).toInt().coerceIn(0, 10)
                        operationStatus.text = if (total > 0L) {
                            "Preparing ISO copy — " + formatBytes(copied) + " / " + formatBytes(total)
                        } else {
                            "Checking selected ISO — " + formatBytes(copied)
                        }
                    }
                }

                prepared = image
                val minimumRequired = image.totalFileBytes + 64L * 1024L * 1024L
                check(minimumRequired < expectedCapacity.byteCount) {
                    "The Windows setup files and filesystem overhead do not fit on this card."
                }

                val manager = getSystemService(Context.USB_SERVICE) as UsbManager
                check(manager.hasPermission(device)) { "USB permission was lost. Reconnect and approve the USB prompt." }
                UsbMassStorageSession.open(manager, device).use { session ->
                    val actualCapacity = session.readCapacity()
                    check(actualCapacity.byteCount == expectedCapacity.byteCount) {
                        "The selected card changed. Read its capacity again before writing."
                    }
                    check(actualCapacity.blockSize == 512) {
                        "Windows 7 Legacy BIOS installer creation requires 512-byte sectors."
                    }
                    runOnUiThread {
                        progressBar.isIndeterminate = false
                        progressBar.progress = 0
                        operationStatus.text = "Formatting card as FAT32…"
                    }
                    session.formatFat32(actualCapacity) { done, total ->
                        runOnUiThread {
                            progressBar.isIndeterminate = false
                            progressBar.progress = if (total <= 0L) 0 else
                                ((done * 10L) / total).toInt().coerceIn(0, 10)
                            operationStatus.text = "Formatting card as FAT32…"
                        }
                    }

                    val mbrCode = assets.open("boot/grub4dos/grldr.mbr").use { it.readBytes() }
                    val grldr = assets.open("boot/grub4dos/grldr").use { it.readBytes() }
                    val menu = assets.open("boot/grub4dos/menu.lst").use { it.readBytes() }
                    session.writeWindows7Installer(
                        image.file, image.entries, mbrCode, grldr, menu, actualCapacity,
                        onProgress = { done, total ->
                            runOnUiThread {
                                progressBar.isIndeterminate = false
                                progressBar.progress = ((done * 90L) / total).toInt().coerceIn(10, 100)
                                operationStatus.text = "Copying and verifying Windows 7 setup files — " +
                                    progressBar.progress + "%"
                            }
                        },
                        onStatus = { message ->
                            runOnUiThread { operationStatus.text = message }
                        }
                    )
                }
                runOnUiThread {
                    progressBar.isIndeterminate = false
                    setBusy(false, "Windows 7 installer written and verified. Boot it in Legacy BIOS mode.")
                    progressBar.progress = 100
                    Toast.makeText(this, "Windows 7 installer USB created.", Toast.LENGTH_LONG).show()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    setBusy(false, "Windows 7 installer creation failed. The card may be partially written.")
                    showError(failure)
                }
            } finally {
                prepared?.cleanup()
            }
        }
    }

    private fun checkedCapacityForSelectedDevice(): DiskCapacity? {
        val device = selectedUsbDevice() ?: return null
        val capacity = diskCapacity
        if (capacity == null || capacityDeviceId != device.deviceId) {
            Toast.makeText(this, "Read this card's capacity first.", Toast.LENGTH_SHORT).show()
            return null
        }
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (!manager.hasPermission(device)) {
            requestUsbAccess()
            return null
        }
        return capacity
    }

    private fun runDiskOperation(
        label: String,
        operation: (UsbMassStorageSession, DiskCapacity) -> Unit
    ) {
        val device = selectedUsbDevice() ?: return
        val expectedCapacity = checkedCapacityForSelectedDevice() ?: return
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        setBusy(true, label)
        ioExecutor.execute {
            try {
                UsbMassStorageSession.open(manager, device).use { session ->
                    val actualCapacity = session.readCapacity()
                    check(actualCapacity.byteCount == expectedCapacity.byteCount) {
                        "The selected card changed after capacity detection. Read its capacity again."
                    }
                    operation(session, actualCapacity)
                }
                runOnUiThread {
                    progressBar.progress = 100
                    setBusy(false, "Completed successfully. The card operation was verified.")
                    Toast.makeText(this, "CQFLASH operation completed.", Toast.LENGTH_LONG).show()
                    readCapacityButton.isEnabled = true
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    setBusy(false, "Operation failed. Do not unplug the reader until USB activity has stopped.")
                    showError(failure)
                }
            }
        }
    }

    private fun publishProgress(done: Long, total: Long, label: String) {
        val percent = if (total <= 0L) 0 else ((done * 100L) / total).toInt().coerceIn(0, 100)
        runOnUiThread {
            progressBar.isIndeterminate = false
            progressBar.progress = percent
            operationStatus.text = label + " — " + percent + "%"
        }
    }

    private fun setBusy(value: Boolean, message: String) {
        busy = value
        if (::operationStatus.isInitialized) operationStatus.text = message
        if (::progressBar.isInitialized) {
            progressBar.isIndeterminate = value && (message.contains("Reading") || message.contains("Creating"))
            if (!value && !message.startsWith("Completed")) progressBar.progress = 0
        }
        updateActionButtons()
    }

    private fun updateActionButtons() {
        if (!::formatButton.isInitialized || !::writeButton.isInitialized) return
        val device = selectedUsbDevice()
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val hasPermission = device != null && manager.hasPermission(device)
        val capacityReady = device != null && capacityDeviceId == device.deviceId && diskCapacity != null
        formatButton.isEnabled = !busy && capacityReady && hasPermission
        if (::bootloaderButton.isInitialized) bootloaderButton.isEnabled = !busy && capacityReady && hasPermission
        val rawAllowed = isRawWriteAllowedForSelectedOs()
        val imageReady = selectedImage != null && selectedImageSize > 0L
        writeButton.isEnabled = !busy && capacityReady && hasPermission && imageReady && rawAllowed
        if (::windows7InstallerButton.isInitialized) {
            val selectedOs = systems.getOrNull(osPicker.selectedItemPosition).orEmpty()
            windows7InstallerButton.isEnabled = !busy && selectedOs.startsWith("Windows 7") &&
                imageReady && capacityReady && hasPermission
        }
        if (::flashAvailability.isInitialized) {
            val selectedOs = systems.getOrNull(osPicker.selectedItemPosition).orEmpty()
            val reason = when {
                busy -> "Please wait: a card operation is running."
                device == null -> "Connect a USB/microSD reader, then tap REFRESH USB DETECTION."
                !hasPermission -> "USB permission needed: tap REQUEST USB ACCESS and approve Android’s prompt."
                !imageReady -> "Select a bootable ISO/IMG file first."
                selectedOs.startsWith("Windows 7") -> "Use CREATE WINDOWS 7 INSTALLER USB for a file-based Legacy BIOS installer."
                !rawAllowed -> "Raw flashing is disabled for Windows setup ISOs."
                !capacityReady -> "Tap READ MICROSD CAPACITY before flashing."
                else -> "Ready to flash: check the selected reader and card size before you continue."
            }
            flashAvailability.text = reason
            flashAvailability.setTextColor(if (writeButton.isEnabled) 0xFF176B24.toInt() else 0xFF26384B.toInt())
        }
        if (::readCapacityButton.isInitialized) readCapacityButton.isEnabled = !busy && device != null && hasPermission
        if (::refreshButton.isInitialized) refreshButton.isEnabled = !busy
        if (::modifyButton.isInitialized) modifyButton.isEnabled = !busy && selectedImage != null
    }

    private fun isRawWriteAllowedForSelectedOs(): Boolean {
        if (!::osPicker.isInitialized) return false
        val os = systems.getOrNull(osPicker.selectedItemPosition) ?: return false
        // Windows setup ISOs are filesystems, not raw disk images.
        return !os.startsWith("Windows")
    }

    private fun showError(failure: Exception) {
        val message = failure.message ?: failure.javaClass.simpleName
        AlertDialog.Builder(this)
            .setTitle("CQFLASH could not finish")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun xpButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            setTextColor(0xFF102B4E.toInt())
            background = xpButtonBackground()
            minimumHeight = dp(42)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { if (!busy) action() }
        }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 16f
        setTextColor(0xFF174A8B.toInt())
        setTypeface(Typeface.DEFAULT_BOLD)
        setPadding(dp(2), dp(16), 0, dp(6))
    }

    private fun bodyText(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        setTextColor(0xFF26384B.toInt())
        setPadding(dp(4), dp(7), dp(4), dp(7))
    }

    private fun xpControlBackground() = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFFFFFFFF.toInt(), 0xFFF7F8FA.toInt())
    ).apply {
        cornerRadius = dp(3).toFloat()
        setStroke(dp(1), 0xFF7F9DB9.toInt())
    }

    private fun xpButtonBackground() = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFFFFFFFF.toInt(), 0xFFE4EDF8.toInt(), 0xFFC8D9EE.toInt())
    ).apply {
        cornerRadius = dp(5).toFloat()
        setStroke(dp(1), 0xFF6B91B8.toInt())
    }

    private fun xpCloseBackground() = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFFFF9A8D.toInt(), 0xFFE34232.toInt(), 0xFFB91C1C.toInt())
    ).apply {
        cornerRadius = dp(5).toFloat()
        setStroke(dp(1), 0xFFFFFFFF.toInt())
    }

    private fun xpInfoBackground() = GradientDrawable().apply {
        setColor(0xFFEAF2FB.toInt())
        cornerRadius = dp(4).toFloat()
        setStroke(dp(1), 0xFF9AB6D2.toInt())
    }

    private fun xpProgressDrawable(): LayerDrawable {
        val track = GradientDrawable().apply {
            setColor(0xFFE7E7E7.toInt())
            cornerRadius = dp(3).toFloat()
            setStroke(dp(1), 0xFF7F9DB9.toInt())
        }
        val fill = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF8EE48E.toInt(), 0xFF32A832.toInt(), 0xFF168516.toInt())
        ).apply { cornerRadius = dp(2).toFloat() }
        val layers = LayerDrawable(arrayOf(track, ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL)))
        layers.setId(0, android.R.id.background)
        layers.setId(1, android.R.id.progress)
        layers.setLayerInset(1, dp(2), dp(2), dp(2), dp(2))
        return layers
    }

    private fun selectionListener(action: () -> Unit) =
        object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                action()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return bytes.toString() + " B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return String.format(Locale.US, "%.2f %s", value, units[unit])
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    @Deprecated("Only the title-bar X button closes CQFLASH.")
    override fun onBackPressed() {
        // Intentionally keep the app open; use the XP-style X button to close it.
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }
}
