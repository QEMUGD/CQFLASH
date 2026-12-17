package com.cqflash.app

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbConstants
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private val pickImageRequest = 1001
    private var selectedImage: Uri? = null
    private lateinit var imageStatus: TextView
    private lateinit var usbStatus: TextView
    private lateinit var compatibility: TextView
    private lateinit var osPicker: Spinner
    private lateinit var modePicker: Spinner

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

    private val modes = listOf(
        "Raw image (copy image sector-by-sector)",
        "Installer files (extract and configure boot files)"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshUsbStatus()
        updateCompatibility()
    }

    private fun buildUi() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
            setBackgroundColor(0xFFF3F6FA.toInt())
        }
        content.addView(TextView(this).apply {
            text = "CQFLASH"
            textSize = 30f
            setTextColor(0xFF142B45.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        content.addView(TextView(this).apply {
            text = "Multi-OS bootable media preparation"
            textSize = 14f
            setTextColor(0xFF526477.toInt())
            setPadding(0, dp(4), 0, dp(14))
        })

        content.addView(sectionTitle("1. Operating system"))
        osPicker = Spinner(this).also { spinner ->
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, systems)
            spinner.onItemSelectedListener = selectionListener { updateCompatibility() }
        }
        content.addView(osPicker, matchWrap())

        content.addView(sectionTitle("2. Image file"))
        content.addView(Button(this).apply {
            text = "SELECT ISO / IMG FILE"
            setOnClickListener { openImagePicker() }
        }, matchWrap())
        imageStatus = bodyText("No image selected")
        content.addView(imageStatus)

        content.addView(sectionTitle("3. Write method"))
        modePicker = Spinner(this).also { spinner ->
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
            spinner.onItemSelectedListener = selectionListener { updateCompatibility() }
        }
        content.addView(modePicker, matchWrap())
        compatibility = bodyText("")
        compatibility.setBackgroundColor(0xFFFFF0D8.toInt())
        compatibility.setPadding(dp(12), dp(12), dp(12), dp(12))
        content.addView(compatibility)

        content.addView(sectionTitle("4. Target computer"))
        val targetPicker = Spinner(this)
        targetPicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf(
            "HP Compaq Presario CQ71 — Legacy BIOS",
            "Lenovo ThinkPad T410 — Legacy BIOS",
            "Other / choose compatible boot mode"
        ))
        content.addView(targetPicker, matchWrap())

        content.addView(sectionTitle("5. USB drive"))
        usbStatus = bodyText("Checking USB host devices…")
        content.addView(usbStatus)
        content.addView(Button(this).apply {
            text = "REFRESH USB DETECTION"
            setOnClickListener { refreshUsbStatus() }
        }, matchWrap())
        content.addView(Button(this).apply {
            text = "REQUEST USB ACCESS"
            setOnClickListener { requestUsbAccess() }
        }, matchWrap())

        content.addView(sectionTitle("6. Prepare USB"))
        content.addView(TextView(this).apply {
            text = "The destructive writer is not enabled yet. This preview will not format, repartition, or erase any drive. A future write screen must show the exact drive model and capacity and require a second confirmation."
            textSize = 14f
            setTextColor(0xFF8A4B00.toInt())
        })
        content.addView(Button(this).apply {
            text = "WRITER NOT READY — NO USB CHANGES"
            isEnabled = false
        }, matchWrap())

        content.addView(TextView(this).apply {
            text = "CQFLASH 0.2 • Free • No ads • No tokens"
            textSize = 12f
            setTextColor(0xFF718096.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(24), 0, 0)
        })

        val scroll = ScrollView(this).apply { addView(content) }
        setContentView(scroll)
    }

    private fun updateCompatibility() {
        val os = systems.getOrNull(osPicker.selectedItemPosition) ?: return
        val mode = modes.getOrNull(modePicker.selectedItemPosition) ?: return
        val note = when {
            os.startsWith("Windows 3.1") || os.startsWith("Windows 95") ->
                "Legacy installers often need floppy images, DOS boot media, or multiple setup disks. A normal modern ISO writer is not enough."
            os.startsWith("Windows 2000") || os.startsWith("Windows XP") || os.startsWith("Windows Vista") ||
                os.startsWith("Windows 7") || os.startsWith("Windows 8") || os.startsWith("Windows 10") ->
                "Windows installer ISOs are not generally hybrid disk images. Raw copying may not boot; installer-file preparation and BIOS boot code may be required."
            os.startsWith("Linux") || os.startsWith("FreeBSD") || os.startsWith("Android-x86") ->
                "Many releases provide hybrid images that can boot when written raw, but this must be checked for the exact image and target firmware."
            else -> "Image layouts differ. CQFLASH must inspect this image before choosing a safe write method."
        }
        val modeNote = if (mode.startsWith("Raw")) {
            " Raw mode overwrites the whole USB and is suitable only when the image is designed to be written as a disk image."
        } else {
            " File-based mode needs OS-specific extraction and bootloader setup."
        }
        compatibility.text = note + modeNote + "\n\nNot yet validated: no USB write is enabled."
    }

    private fun openImagePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickImageRequest)
    }

    @Deprecated("Deprecated by platform; retained for broad Android compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickImageRequest && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            selectedImage = uri
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) { }
            val name = queryDisplayName(uri) ?: uri.lastPathSegment ?: "Selected image"
            imageStatus.text = "Selected: $name\nImage inspection is not implemented yet."
            Toast.makeText(this, "Image selected", Toast.LENGTH_SHORT).show()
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

    override fun onResume() {
        super.onResume()
        if (::usbStatus.isInitialized) refreshUsbStatus()
    }


    private fun requestUsbAccess() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = manager.deviceList.values.filter { device ->
            (0 until device.interfaceCount).any {
                device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE
            }
        }
        if (devices.isEmpty()) {
            Toast.makeText(this, "No USB mass-storage reader found", Toast.LENGTH_SHORT).show()
            return
        }
        devices.filterNot { manager.hasPermission(it) }.forEach { device ->
            val permissionIntent = PendingIntent.getBroadcast(
                this,
                device.deviceId,
                Intent("com.cqflash.app.USB_PERMISSION").setPackage(packageName),
                if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                else PendingIntent.FLAG_UPDATE_CURRENT
            )
            manager.requestPermission(device, permissionIntent)
        }
        if (devices.all { manager.hasPermission(it) }) {
            Toast.makeText(this, "USB access already granted", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Approve the Android USB access prompt, then tap refresh", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshUsbStatus() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = manager.deviceList.values.toList()
        if (devices.isEmpty()) {
            usbStatus.text = "No USB host devices detected. Connect the Kingston reader through USB-C OTG, insert the microSD card, then refresh."
            return
        }

        val reports = devices.map { device ->
            val isKingston = device.vendorId == 0x0951 ||\n                device.manufacturerName?.contains("Kingston", ignoreCase = true) == true ||\n                device.productName?.contains("Kingston", ignoreCase = true) == true
            val massStorageInterfaces = (0 until device.interfaceCount)
                .map { device.getInterface(it) }
                .filter { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }

            buildString {
                append(if (isKingston) "KINGSTON DEVICE DETECTED" else "USB DEVICE DETECTED")
                append("\n")
                append(device.productName ?: device.deviceName)
                device.manufacturerName?.let { append(" • ").append(it) }
                append(String.format(Locale.US, "\nVID %04X / PID %04X", device.vendorId, device.productId))
                if (massStorageInterfaces.isNotEmpty()) {
                    append("\nMass Storage interface: FOUND")
                    massStorageInterfaces.forEach { usbInterface ->
                        append(String.format(
                            Locale.US,
                            "\n  Interface %d • subclass %02X • protocol %02X • endpoints %d",
                            usbInterface.id,
                            usbInterface.interfaceSubclass,
                            usbInterface.interfaceProtocol,
                            usbInterface.endpointCount
                        ))
                    }
                    val botSupported = massStorageInterfaces.any {
                        it.interfaceSubclass == 0x06 && it.interfaceProtocol == 0x50
                    }
                    append(if (botSupported) "\nUSB Mass Storage Bulk-Only Transport: detected" else "\nMass-storage transport needs further inspection")
                } else {
                    append("\nMass Storage interface: not exposed")
                }
                append("\nAndroid USB permission: ")
                append(if (manager.hasPermission(device)) "granted" else "not yet granted")
            }
        }
        usbStatus.text = reports.joinToString("\n\n") +
            "\n\nReader detection does not reveal the microSD capacity yet. CQFLASH still needs a tested SCSI read-capacity and safe-write backend. No data has been changed."
    }


    private fun selectionListener(action: () -> Unit) =
        object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                action()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 18f
        setTextColor(0xFF142B45.toInt())
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, dp(18), 0, dp(6))
    }

    private fun bodyText(value: String) = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(0xFF394B5E.toInt())
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
