package com.example.usbscreenmirror

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private lateinit var tvIpInfo: TextView
    private lateinit var spinnerRes: Spinner
    private lateinit var spinnerFps: Spinner
    private lateinit var spinnerBitrate: Spinner
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button

    private val resOptions = listOf(0, 1280, 1600, 1920, 2400)
    private val resLabels = listOf(
        "Gốc 100% (Độ phân giải thật)",
        "1280p (Độ trễ thấp nhất)",
        "1600p (Cân bằng)",
        "1920p (Full HD)",
        "2400p (2K+)"
    )

    private val fpsOptions = listOf(60, 90, 120)
    private val fpsLabels = listOf("60 FPS", "90 FPS", "120 FPS (Mượt nhất)")

    private val bitrateOptions = listOf(8_000_000, 12_000_000, 16_000_000, 24_000_000)
    private val bitrateLabels = listOf("8 Mbps", "12 Mbps (Khuyên dùng)", "16 Mbps", "24 Mbps (Nét nhất)")

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val maxDim = resOptions[spinnerRes.selectedItemPosition]
            val fps = fpsOptions[spinnerFps.selectedItemPosition]
            val bitrate = bitrateOptions[spinnerBitrate.selectedItemPosition]

            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, result.data)
                putExtra(ScreenCaptureService.EXTRA_MAX_DIM, maxDim)
                putExtra(ScreenCaptureService.EXTRA_FPS, fps)
                putExtra(ScreenCaptureService.EXTRA_BITRATE, bitrate)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            btnStart.isEnabled = false
            btnStop.isEnabled = true
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvIpInfo = findViewById(R.id.tvIpInfo)
        spinnerRes = findViewById(R.id.spinnerResolution)
        spinnerFps = findViewById(R.id.spinnerFps)
        spinnerBitrate = findViewById(R.id.spinnerBitrate)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)

        spinnerRes.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resLabels)
        spinnerRes.setSelection(0)

        spinnerFps.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, fpsLabels)
        spinnerFps.setSelection(2)

        spinnerBitrate.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, bitrateLabels)
        spinnerBitrate.setSelection(1)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        btnStart.setOnClickListener {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mgr.createScreenCaptureIntent())
        }

        btnStop.setOnClickListener {
            val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_STOP
            }
            startService(stopIntent)
            btnStart.isEnabled = true
            btnStop.isEnabled = false
        }

        findViewById<Button>(R.id.btnRefreshIp).setOnClickListener {
            updateIpDisplay()
        }

        updateIpDisplay()
    }

    override fun onResume() {
        super.onResume()
        updateIpDisplay()
    }

    private fun updateIpDisplay() {
        val ips = mutableListOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        val tag = if (nif.name.contains("rndis", true) || nif.name.contains("usb", true)) {
                            " [USB]"
                        } else {
                            ""
                        }
                        ips.add("${nif.name}$tag: ${addr.hostAddress}:${ScreenCaptureService.SERVER_PORT}")
                    }
                }
            }
        } catch (_: Exception) {
        }

        tvIpInfo.text = if (ips.isEmpty()) {
            "Chưa thấy IP mạng. Hãy bật USB Tethering rồi bấm Làm mới."
        } else {
            "Địa chỉ lắng nghe:
" + ips.joinToString("
")
        }
    }
}
