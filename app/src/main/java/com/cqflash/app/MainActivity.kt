package com.cqflash.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private val pickIsoRequest = 1001
    private var selectedIso: Uri? = null
    private lateinit var isoStatus: TextView
    private lateinit var usbStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshUsbStatus()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(0xFFF3F6FA.toInt())
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        content.addView(TextView(this).apply {
            text = "CQFLASH"
            textSize = 30f
            setTextColor(0xFF142B45.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        content.addView(TextView(this).apply {
            text = "Windows USB preparation • Android edition"
            textSize = 14f
            setTextColor(0xFF526477.toInt())
            setPadding(0, dp(4), 0, dp(20))
        })
        content.addView(sectionTitle("1. Choose a Windows ISO"))
        content.addView(Button(this).apply {
            text = "SELECT ISO FILE"
            setOnClickListener { openIsoPicker() }
        }, matchWrap())
        isoStatus = bodyText("No ISO selected")
        content.addView(isoStatus)

        content.addView(sectionTitle("2. Choose target laptop"))
        val deviceGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        deviceGroup.addView(RadioButton(this).apply {
            id = 71
            text = "HP Compaq Presario CQ71 — Legacy BIOS"
            isChecked = true
        })
        deviceGroup.addView(RadioButton(this).apply {
            id = 410
            text = "Lenovo ThinkPad T410 — Legacy BIOS"
        })
        content.addView(deviceGroup)

        content.addView(sectionTitle("3. USB device"))
        usbStatus = bodyText("Checking for USB devices…")
        content.addView(usbStatus)
        content.addView(Button(this).apply {
            text = "REFRESH USB DETECTION"
            setOnClickListener { refreshUsbStatus() }
        }, matchWrap())

        content.addView(sectionTitle("4. Write"))
        content.addView(TextView(this).apply {
            text = "USB writing is not enabled in this preview. A reliable Windows installer needs correct partitioning, boot files and a BIOS-compatible boot sector. This build will not erase or modify a USB drive."
            textSize = 14f
            setTextColor(0xFF8A4B00.toInt())
            setBackgroundColor(0xFFFFF0D8.toInt())
            setPadding(dp(12), dp(12), dp(12), dp(12))
        })
        content.addView(Button(this).apply {
            text = "WRITING BACKEND NOT READY"
            isEnabled = false
        }, matchWrap())

        content.addView(TextView(this).apply {
            text = "CQFLASH 0.1 • Free • No ads • No tokens"
            textSize = 12f
            setTextColor(0xFF718096.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, 0)
        })
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(page)
    }

    private fun openIsoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/x-iso9660-image",
                "application/octet-stream"
            ))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickIsoRequest)
    }

    @Deprecated("Deprecated by platform; retained for broad Android compatibility in this starter.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickIsoRequest && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            selectedIso = uri
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Some document providers do not offer persistable grants.
            }
            val name = queryDisplayName(uri) ?: uri.lastPathSegment ?: "Selected ISO"
            isoStatus.text = "Selected: $name\nFile access granted. ISO structure validation is not implemented yet."
            Toast.makeText(this, "ISO selected", Toast.LENGTH_SHORT).show()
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

    private fun refreshUsbStatus() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = manager.deviceList.values
        usbStatus.text = if (devices.isEmpty()) {
            "No USB host devices detected. Connect a USB drive using an OTG adapter, then refresh."
        } else {
            "USB device(s) detected: " + devices.joinToString { device ->
                String.format(Locale.US, "VID %04X / PID %04X", device.vendorId, device.productId)
            } + "\nDetection does not mean the drive can safely be partitioned or written."
        }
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
