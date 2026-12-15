package com.example.usbscreenmirror

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket

class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_DATA = "EXTRA_DATA"
        const val EXTRA_MAX_DIM = "EXTRA_MAX_DIM"
        const val EXTRA_FPS = "EXTRA_FPS"
        const val EXTRA_BITRATE = "EXTRA_BITRATE"
        const val SERVER_PORT = 27183
        private const val CHANNEL_ID = "usb_screen_mirror_channel"
        private const val NOTIF_ID = 1001
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())
    private var serverSocket: ServerSocket? = null
    private var mediaProjection: MediaProjection? = null
    private var mediaCodec: MediaCodec? = null
    private var virtualDisplay: VirtualDisplay? = null

    private var videoWidth = 1080
    private var videoHeight = 2400
    private var videoFps = 120
    private var videoBitrate = 12_000_000
    private var screenDpi = 440

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundNotification()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
                @Suppress("DEPRECATION")
                val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
                val maxDim = intent.getIntExtra(EXTRA_MAX_DIM, 0)
                videoFps = intent.getIntExtra(EXTRA_FPS, 120)
                videoBitrate = intent.getIntExtra(EXTRA_BITRATE, 12_000_000)

                if (resultCode != -1 && data != null) {
                    computeVideoSize(maxDim)
                    val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjection = mgr.getMediaProjection(resultCode, data)
                    mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                        override fun onStop() {
                            stopSelf()
                        }
                    }, null)
                    startTcpServer()
                } else {
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "USB Screen Mirror",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("USB Screen Mirror đang chạy")
            .setContentText("Độ phân giải ${videoWidth}x${videoHeight} @ ${videoFps} FPS (cổng $SERVER_PORT)")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun computeVideoSize(maxDim: Int) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        screenDpi = metrics.densityDpi

        val rawW = metrics.widthPixels
        val rawH = metrics.heightPixels
        val longest = maxOf(rawW, rawH)
        val scale = if (maxDim > 0 && longest > maxDim) maxDim.toFloat() / longest else 1.0f

        videoWidth = ((rawW * scale).toInt() / 16) * 16
        videoHeight = ((rawH * scale).toInt() / 16) * 16
    }

    private fun startTcpServer() {
        serviceScope.launch {
            try {
                serverSocket = ServerSocket(SERVER_PORT).apply {
                    reuseAddress = true
                }
                while (isActive) {
                    val client = serverSocket?.accept() ?: break
                    handleClient(client)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.sendBufferSize = 131072
            val out = client.getOutputStream()
            streamScreenToOutput(out)
        } catch (_: Exception) {
        } finally {
            stopEncoder()
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun streamScreenToOutput(out: OutputStream) {
        val format = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            videoWidth,
            videoHeight
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, videoBitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, videoFps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LATENCY, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                setInteger(MediaFormat.KEY_OPERATING_RATE, videoFps)
            }
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = codec.createInputSurface()
        codec.start()
        mediaCodec = codec

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "UsbScreenMirrorDisplay",
            videoWidth,
            videoHeight,
            screenDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            inputSurface,
            null,
            null
        )

        val syncBundle = Bundle().apply {
            putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
        }
        codec.setParameters(syncBundle)

        val bufferInfo = MediaCodec.BufferInfo()
        while (serviceScope.isActive) {
            val idx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
            if (idx >= 0) {
                val encodedData = codec.getOutputBuffer(idx)
                if (encodedData != null && bufferInfo.size > 0) {
                    encodedData.position(bufferInfo.offset)
                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                    val bytes = ByteArray(bufferInfo.size)
                    encodedData.get(bytes)
                    out.write(bytes)
                    out.flush()
                }
                codec.releaseOutputBuffer(idx, false)
            }
        }
    }

    private fun stopEncoder() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            mediaCodec?.stop()
            mediaCodec?.release()
        } catch (_: Exception) {
        }
        mediaCodec = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopEncoder()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        serviceScope.cancel()
    }
}
