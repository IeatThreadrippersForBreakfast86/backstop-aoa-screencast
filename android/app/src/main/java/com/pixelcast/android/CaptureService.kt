package com.pixelcast.android

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer

/**
 * Foreground service that owns MediaProjection, the H.264 encoder and the virtual display.
 *
 * Started only after the user accepted the Android screen capture dialog. The projection
 * token is passed in; it is never persisted, because capture permission never persists.
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "com.pixelcast.android.action.START"
        const val ACTION_STOP = "com.pixelcast.android.action.STOP"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_FPS = "fps"
        const val EXTRA_BITRATE = "bitrate"

        private const val NOTIFICATION_ID = 42
        private const val CHANNEL_ID = "pixelcast_capture"
        private const val TAG = "PixelCastService"
    }

    private val handler = Handler(Looper.getMainLooper())

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var encoder: VideoEncoder? = null
    private var virtualDisplay: VirtualDisplay? = null

    private var codedWidth = 0
    private var codedHeight = 0
    private var codedFps = 0
    private var codedBitrate = 0
    private var finishing = false

    private var lastBytes = 0L
    private var lastStatsAt = 0L

    private val hostControl: (Int, ByteArray) -> Unit = { type, payload ->
        handleHostControl(type, payload)
    }

    /** The cable is the connection: if the accessory goes away, the session ends. */
    private val linkState: (AoaTransport.State, String) -> Unit = { state, detail ->
        val lost = state == AoaTransport.State.CLOSED ||
            state == AoaTransport.State.NO_ACCESSORY ||
            state == AoaTransport.State.ERROR
        if (lost && CastState.casting) {
            handler.post { finishCasting("USB link lost: $detail") }
        }
    }

    private val statsTick = object : Runnable {
        override fun run() {
            val snapshot = Link.snapshot()
            val now = SystemClock.elapsedRealtime()
            if (snapshot != null) {
                val elapsed = now - lastStatsAt
                if (elapsed >= 250) {
                    val delta = snapshot.bytesSent - lastBytes
                    val kbps = ((delta * 8) / elapsed).toInt()
                    CastState.measuredKbps = if (kbps >= 0) kbps else 0
                    lastBytes = snapshot.bytesSent
                    lastStatsAt = now
                }
                CastState.framesSent = snapshot.framesQueued.toInt()
                CastState.framesDropped = snapshot.framesDropped.toInt()
                CastState.queueDepth = snapshot.queueDepth
                if (snapshot.open && CastState.casting) {
                    Link.sendMessage(
                        Protocol.MSG_STATS,
                        Protocol.statsPayload(
                            snapshot.framesQueued.toInt(),
                            snapshot.framesDropped.toInt(),
                            CastState.measuredKbps,
                            CastState.encodeUsAvg,
                            snapshot.queueDepth,
                            snapshot.writeUsAvg
                        )
                    )
                }
            }
            if (CastState.casting) handler.postDelayed(this, 500)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Link.init(applicationContext)
        Link.addControlListener(hostControl)
        Link.addStateListener(linkState)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                finishCasting("Stopped by the user")
                return START_NOT_STICKY
            }

            ACTION_START -> startCapture(intent)
            else -> Log.w(TAG, "unknown action ${intent?.action}")
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        finishCasting("Task removed")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        Link.removeControlListener(hostControl)
        Link.removeStateListener(linkState)
        finishCasting("Service destroyed")
        super.onDestroy()
    }

    // ------------------------------------------------------------------ capture

    private fun startCapture(intent: Intent) {
        if (CastState.casting) return
        // A previous session left this true; every new start needs a clean teardown path.
        finishing = false

        codedWidth = intent.getIntExtra(EXTRA_WIDTH, 0)
        codedHeight = intent.getIntExtra(EXTRA_HEIGHT, 0)
        codedFps = intent.getIntExtra(EXTRA_FPS, 60)
        codedBitrate = intent.getIntExtra(EXTRA_BITRATE, 20_000_000)
        if (codedWidth <= 0 || codedHeight <= 0) {
            val (displayWidth, displayHeight) = Settings.displaySize(this)
            val (w, h) = Settings.codedSize(
                displayWidth,
                displayHeight,
                Settings.resolutionLongEdges[0]
            )
            codedWidth = w
            codedHeight = h
        }

        // Foreground first: Android 14+ requires a running mediaProjection service
        // before getMediaProjection() is called.
        startForegroundInternal()

        val snapshot = Link.snapshot()
        if (snapshot == null || !snapshot.open) {
            fail("USB accessory link is not open. Connect the USB cable and try again.")
            return
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = getResultData(intent)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            fail("Screen capture permission was not granted.")
            return
        }

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mediaProjection = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            fail("Cannot start screen capture: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        if (mediaProjection == null) {
            fail("Cannot start screen capture: the system returned no projection.")
            return
        }
        projection = mediaProjection

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                finishCasting("Screen capture stopped by Android")
            }
        }
        projectionCallback = callback
        mediaProjection.registerCallback(callback, handler)

        // Mark the session live before the encoder starts, otherwise the first frames
        // that the drain thread produces would be discarded.
        lastBytes = 0
        lastStatsAt = SystemClock.elapsedRealtime()
        CastState.begin(codedWidth, codedHeight, codedFps, codedBitrate)

        val videoEncoder = VideoEncoder(
            width = codedWidth,
            height = codedHeight,
            fps = codedFps,
            bitrate = codedBitrate,
            onCsd = { csd -> onCodecConfig(csd) },
            onFrame = { seq, keyframe, ptsUs, buffer, length, release ->
                onEncodedFrame(seq, keyframe, ptsUs, buffer, length, release)
            },
            onError = { message -> fail(message) }
        )
        val encoderError = videoEncoder.start()
        if (encoderError != null) {
            fail(encoderError)
            return
        }
        encoder = videoEncoder

        val surface = videoEncoder.inputSurface
        if (surface == null) {
            fail("Encoder did not provide an input surface.")
            return
        }

        val density = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        try {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                "PixelCast",
                codedWidth,
                codedHeight,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null
            )
        } catch (t: Throwable) {
            fail("Cannot mirror the display: ${t.javaClass.simpleName}: ${t.message}")
            return
        }

        handler.removeCallbacks(statsTick)
        handler.post(statsTick)
        Log.i(TAG, "casting started ${codedWidth}x$codedHeight @ $codedFps fps, $codedBitrate bit/s")
    }

    private fun getResultData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    private fun onCodecConfig(csd: ByteArray) {
        if (csd.isEmpty()) return
        Link.sendMessage(
            Protocol.MSG_CONFIG,
            Protocol.configPayload(codedWidth, codedHeight, codedFps, codedBitrate, csd)
        )
    }

    private fun onEncodedFrame(
        seq: Int,
        keyframe: Boolean,
        ptsUs: Long,
        buffer: ByteBuffer,
        length: Int,
        release: () -> Unit
    ) {
        if (!CastState.casting) {
            release()
            return
        }
        // Capture to encode latency, measured on the same monotonic clock the codec uses.
        val latencyUs = (System.nanoTime() / 1000L) - ptsUs
        if (latencyUs in 0..2_000_000) {
            val previous = CastState.encodeUsAvg
            CastState.encodeUsAvg =
                if (previous == 0) latencyUs.toInt() else ((previous * 7 + latencyUs) / 8).toInt()
        }

        val crc = Protocol.crc32Of(buffer, length)
        val flags = if (keyframe) Protocol.VIDEO_FLAG_KEYFRAME else 0
        val videoHeader = Protocol.videoHeader(
            seq, flags, ptsUs, codedWidth, codedHeight, length, crc
        )
        val messageHeader = Protocol.header(
            Protocol.MSG_VIDEO,
            Protocol.VIDEO_HEADER_SIZE + length,
            System.nanoTime() / 1000L
        )
        val prefix = ByteArray(messageHeader.size + videoHeader.size)
        System.arraycopy(messageHeader, 0, prefix, 0, messageHeader.size)
        System.arraycopy(videoHeader, 0, prefix, messageHeader.size, videoHeader.size)
        Link.enqueueVideo(prefix, buffer, length, release)
    }

    private fun handleHostControl(type: Int, payload: ByteArray) {
        when (type) {
            Protocol.MSG_KEYFRAME_REQUEST -> encoder?.requestKeyFrame()
            Protocol.MSG_SET_BITRATE -> {
                if (payload.size >= 4) {
                    val bitrate = Protocol.le32(payload, 0)
                    if (bitrate in 500_000..80_000_000) {
                        codedBitrate = bitrate
                        encoder?.setBitrate(bitrate)
                        CastState.bitrate = bitrate
                    }
                }
            }
        }
    }

    // ----------------------------------------------------------------- teardown

    private fun fail(message: String) {
        Log.e(TAG, message)
        CastState.lastError = message
        finishCasting(message)
    }

    private fun finishCasting(reason: String) {
        if (finishing) return
        finishing = true
        handler.removeCallbacks(statsTick)

        val wasCasting = CastState.casting
        // Stop accepting frames, drop the queued ones and let the writer finish the frame
        // it is sending. Only then may the codec release its output buffers.
        CastState.casting = false
        Link.flushVideoFrames()
        if (wasCasting) {
            Link.sendMessage(Protocol.MSG_STOP, Protocol.stopPayload(0, 0))
        }

        val videoEncoder = encoder
        encoder = null
        try {
            videoEncoder?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "encoder stop failed", t)
        }

        val display = virtualDisplay
        virtualDisplay = null
        try {
            display?.release()
        } catch (t: Throwable) {
            Log.w(TAG, "virtual display release failed", t)
        }

        val callback = projectionCallback
        projectionCallback = null
        val mediaProjection = projection
        projection = null
        if (callback != null) {
            try {
                mediaProjection?.unregisterCallback(callback)
            } catch (_: Throwable) {
            }
        }
        try {
            mediaProjection?.stop()
        } catch (_: Throwable) {
        }

        CastState.casting = false
        CastState.queueDepth = 0
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        stopSelf()
        Log.i(TAG, "casting finished: $reason")
    }

    // --------------------------------------------------------------- foreground

    private fun startForegroundInternal() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.channel_description)
            manager.createNotificationChannel(channel)
        }

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (codedWidth > 0) {
            "USB · ${codedWidth}×$codedHeight @ $codedFps fps"
        } else {
            "Sending the screen over USB"
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notification),
                    getString(R.string.notification_stop),
                    stopIntent
                ).build()
            )

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                builder.build(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, builder.build())
        }
    }
}
