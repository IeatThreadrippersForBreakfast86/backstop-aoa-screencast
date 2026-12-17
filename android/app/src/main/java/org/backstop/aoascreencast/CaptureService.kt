package org.backstop.aoascreencast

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
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground service that owns MediaProjection, the H.264 encoder and the virtual display.
 *
 * Started only after the user accepted the Android screen capture dialog. The projection
 * token is passed in; it is never persisted, because capture permission never persists.
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "org.backstop.aoascreencast.action.START"
        const val ACTION_STOP = "org.backstop.aoascreencast.action.STOP"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_FPS = "fps"
        const val EXTRA_BITRATE = "bitrate"
        const val EXTRA_LONG_EDGE = "longEdge"

        private const val NOTIFICATION_ID = 42
        private const val CHANNEL_ID = "backstop_capture"
        private const val TAG = "BackstopService"

        /** A rotation animation fires many callbacks; reconfigure once it has settled. */
        private const val RECONFIGURE_DELAY_MS = 300L

        /** Attempts to rebuild the stream at a new shape before keeping the current one. */
        private const val MAX_RECONFIGURE_ATTEMPTS = 20

        /** Attempts to rebuild a working encoder after a codec error, before giving up. */
        private const val MAX_RECOVERY_ATTEMPTS = 8
    }

    private val handler = Handler(Looper.getMainLooper())

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null

    /** The encoder whose frames go to the desktop. Written on main, read by every thread. */
    @Volatile private var encoder: VideoEncoder? = null

    /** The encoder being prepared for a rotation; not live until the display feeds it. */
    @Volatile private var pendingEncoder: VideoEncoder? = null

    /** CONFIG of the pending encoder. Written by its drain thread, read on the main thread. */
    private val pendingCsd = AtomicReference<ByteArray?>(null)

    private var virtualDisplay: VirtualDisplay? = null

    private var codedWidth = 0
    private var codedHeight = 0
    private var codedFps = 0
    private var codedBitrate = 0
    private var finishing = false

    // Live display geometry, kept so a rotation can rebuild the stream at the new shape.
    private var longEdge = 0
    private var displayWidth = 0
    private var displayHeight = 0
    private var displayDensity = 160
    private var displayManager: DisplayManager? = null
    private var reconfiguring = false
    private var reconfigureAttempts = 0

    // Encoder recovery. A codec error while casting is repaired, not fatal by itself.
    private var recoveryAttempts = 0
    private var lastRecoveryAt = 0L
    private var recoveryScheduled = false
    private var lastEncoderError: String? = null
    private val lastLiveFrameAt = AtomicLong(0L)

    // Size the system reported for the captured display; it can arrive before the metrics.
    private var reportedDisplaySize: Pair<Int, Int>? = null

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

    /** Rotation of the phone while casting: the coded frame follows the new shape. */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}

        override fun onDisplayRemoved(displayId: Int) {}

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != android.view.Display.DEFAULT_DISPLAY) return
            scheduleReconfigure()
        }
    }

    private val reconfigureTick = Runnable { applyDisplayGeometry() }

    private val recoveryTick = Runnable {
        recoveryScheduled = false
        recoverStream()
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

        val (currentWidth, currentHeight) = Settings.displaySize(this)
        displayWidth = currentWidth
        displayHeight = currentHeight
        displayDensity = resources.displayMetrics.densityDpi.coerceAtLeast(160)

        longEdge = intent.getIntExtra(EXTRA_LONG_EDGE, Settings.resolutionLongEdges[0])
        if (longEdge != 0 && longEdge !in 320..4096) {
            longEdge = Settings.resolutionLongEdges[0]
        }

        codedWidth = intent.getIntExtra(EXTRA_WIDTH, 0)
        codedHeight = intent.getIntExtra(EXTRA_HEIGHT, 0)
        codedFps = intent.getIntExtra(EXTRA_FPS, 60)
        codedBitrate = intent.getIntExtra(EXTRA_BITRATE, 20_000_000)
        if (codedWidth <= 0 || codedHeight <= 0) {
            val (w, h) = Settings.codedSize(displayWidth, displayHeight, longEdge)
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

            // Android 14+ reports a change of the captured region here. The display
            // listener below covers older versions and app window changes.
            override fun onCapturedContentResize(width: Int, height: Int) {
                if (width > 0 && height > 0) {
                    reportedDisplaySize = width to height
                    scheduleReconfigure()
                }
            }
        }
        projectionCallback = callback
        mediaProjection.registerCallback(callback, handler)

        // Mark the session live before the encoder starts, otherwise the first frames
        // that the drain thread produces would be discarded.
        lastBytes = 0
        lastStatsAt = SystemClock.elapsedRealtime()
        recoveryAttempts = 0
        lastRecoveryAt = 0
        recoveryScheduled = false
        lastEncoderError = null
        lastLiveFrameAt.set(0)
        pendingCsd.set(null)
        CastState.begin(codedWidth, codedHeight, codedFps, codedBitrate)

        val startWidth = codedWidth
        val startHeight = codedHeight
        val videoEncoder = createEncoder(startWidth, startHeight)
        // Live before start(): the codec reports its first CONFIG from its own thread.
        encoder = videoEncoder
        val encoderError = videoEncoder.start()
        if (encoderError != null) {
            encoder = null
            fail(encoderError)
            return
        }

        val surface = videoEncoder.inputSurface
        if (surface == null) {
            fail("Encoder did not provide an input surface.")
            return
        }

        try {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                "Backstop AOA Screencast",
                codedWidth,
                codedHeight,
                displayDensity,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null
            )
        } catch (t: Throwable) {
            fail("Cannot mirror the display: ${t.javaClass.simpleName}: ${t.message}")
            return
        }

        startWatchingDisplay()
        handler.removeCallbacks(statsTick)
        handler.post(statsTick)
        Log.i(TAG, "casting started ${codedWidth}x$codedHeight @ $codedFps fps, $codedBitrate bit/s")
    }

    // ---------------------------------------------------------------- rotation

    private fun startWatchingDisplay() {
        val manager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
        if (displayManager === manager) return
        displayManager = manager
        try {
            manager.registerDisplayListener(displayListener, handler)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot watch the display for rotation", t)
        }
    }

    private fun stopWatchingDisplay() {
        handler.removeCallbacks(reconfigureTick)
        val manager = displayManager ?: return
        displayManager = null
        try {
            manager.unregisterDisplayListener(displayListener)
        } catch (_: Throwable) {
        }
    }

    /** A display change, a resize report or a rotation all come here, once each burst. */
    private fun scheduleReconfigure() {
        if (!CastState.casting) return
        handler.removeCallbacks(reconfigureTick)
        reconfigureAttempts = 0
        handler.postDelayed(reconfigureTick, RECONFIGURE_DELAY_MS)
    }

    /** The plausible size the system reported for the captured region, if one is waiting. */
    private fun takeReportedSize(): Pair<Int, Int>? {
        val reported = reportedDisplaySize ?: return null
        reportedDisplaySize = null
        if (reported.first < 320 || reported.second < 320) return null
        if (reported.first > 8192 || reported.second > 8192) return null
        return reported
    }

    /** The captured display size right now: the reported size when plausible, else metrics. */
    private fun currentDisplayGeometry(): Pair<Int, Int> =
        takeReportedSize() ?: Settings.displaySize(this)

    /**
     * Called once the display has settled after a rotation. The display metrics can lag the
     * callback by a frame or two, so read them again and retry briefly when they still show
     * the old geometry. A failure never ends the session: the current stream keeps running.
     */
    private fun applyDisplayGeometry() {
        if (!CastState.casting) return
        try {
            applyDisplayGeometryOnce()
        } catch (t: Throwable) {
            Log.w(TAG, "rotation check failed", t)
            retryGeometry()
        }
    }

    private fun applyDisplayGeometryOnce() {
        if (!CastState.casting) return
        val reported = takeReportedSize()
        if (reported != null && reported.first == displayWidth && reported.second == displayHeight) {
            // The system reports the shape the stream already has. Nothing changed.
            reconfigureAttempts = 0
            return
        }
        val (width, height) = reported ?: Settings.displaySize(this)
        if (width == displayWidth && height == displayHeight) {
            // The metrics still show the old shape. Look again shortly.
            retryGeometry()
            return
        }

        val (codedW, codedH) = Settings.codedSize(width, height, longEdge)
        if (codedW == codedWidth && codedH == codedHeight) {
            // The display changed but the coded frame is the same size; nothing to rebuild.
            displayWidth = width
            displayHeight = height
            reconfigureAttempts = 0
            return
        }
        if (reconfiguring) return

        // The old encoder is healthy here, so a failed switch puts the display back on it.
        if (switchStream(width, height, codedW, codedH, restoreOnFail = true)) {
            reconfigureAttempts = 0
        } else {
            if (encoder?.hasFailed() == true) {
                // The failed switch also stopped the old encoder. Rebuild it with a new one.
                if (lastEncoderError == null) {
                    lastEncoderError = "Encoder failed during rotation"
                }
                scheduleRecovery()
            }
            retryGeometry()
        }
    }

    private fun retryGeometry() {
        if (reconfigureAttempts >= MAX_RECONFIGURE_ATTEMPTS) {
            reconfigureAttempts = 0
            Log.w(TAG, "giving up on the new display geometry for now")
            return
        }
        reconfigureAttempts++
        handler.postDelayed(reconfigureTick, RECONFIGURE_DELAY_MS)
    }

    /**
     * Builds an encoder whose callbacks belong to the live stream only.
     *
     * A rotation keeps two encoders alive for a moment. Frames and CONFIG messages from a
     * replaced encoder are dropped instead of reaching the desktop with the wrong shape, an
     * error from an encoder that never went live is ignored, and an error from the live one
     * starts a rebuild instead of ending the session. The codec calls these callbacks from
     * its drain thread.
     */
    private fun createEncoder(width: Int, height: Int): VideoEncoder {
        var self: VideoEncoder? = null
        val created = VideoEncoder(
            width = width,
            height = height,
            fps = codedFps,
            bitrate = codedBitrate,
            onCsd = { csd ->
                val source = self
                when {
                    source == null -> {}
                    source === encoder -> onCodecConfig(csd, width, height)
                    source === pendingEncoder -> pendingCsd.set(csd)
                }
            },
            onFrame = { seq, keyframe, ptsUs, buffer, length, release ->
                val source = self
                if (source != null && source === encoder) {
                    onEncodedFrame(
                        seq, keyframe, ptsUs, buffer, length, release, width, height
                    )
                } else {
                    release()
                }
            },
            onError = { message ->
                val source = self
                if (source != null) {
                    handler.post { handleEncoderError(source, message) }
                }
            }
        )
        self = created
        return created
    }

    private fun handleEncoderError(source: VideoEncoder, message: String) {
        if (source !== encoder) {
            // An encoder prepared for a rotation, or one already replaced. The stream that
            // is live now is a different codec, so this error does not touch it.
            Log.w(TAG, "ignoring an error from an encoder that is not live: $message")
            return
        }
        if (!CastState.casting) return
        // A live codec error must not end the cast by itself. The projection is still valid,
        // so the encoder is rebuilt at the current shape. Only repeated failures end it.
        Log.w(TAG, "live encoder failed: $message")
        lastEncoderError = message
        scheduleRecovery()
    }

    private fun scheduleRecovery() {
        if (!CastState.casting || recoveryScheduled) return
        recoveryScheduled = true
        handler.removeCallbacks(recoveryTick)
        handler.postDelayed(recoveryTick, RECONFIGURE_DELAY_MS)
    }

    /**
     * Rebuilds the stream after the live encoder reported an error.
     *
     * Rotation can upset a codec on some phones, and that must not end the screen capture.
     * A fresh encoder is created, the same virtual display is moved onto it and the desktop
     * gets a new CONFIG. The attempt is repeated a few times before the session is ended.
     */
    private fun recoverStream() {
        if (!CastState.casting) return
        if (reconfiguring) {
            scheduleRecovery()
            return
        }
        if (virtualDisplay == null) {
            fail(lastEncoderError ?: "The encoder stopped")
            return
        }
        val now = SystemClock.elapsedRealtime()
        // Frames from a working encoder mean the previous attempt succeeded.
        if (lastLiveFrameAt.get() > lastRecoveryAt) recoveryAttempts = 0
        if (now - lastRecoveryAt > 10_000) recoveryAttempts = 0
        lastRecoveryAt = now
        if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            fail(lastEncoderError ?: "The encoder failed again and again")
            return
        }

        val (width, height) = currentDisplayGeometry()
        val (codedW, codedH) = Settings.codedSize(width, height, longEdge)
        val live = encoder
        if (live != null && !live.hasFailed() &&
            codedW == codedWidth && codedH == codedHeight &&
            width == displayWidth && height == displayHeight
        ) {
            // The rotation path already rebuilt the stream at the right shape.
            lastEncoderError = null
            return
        }

        recoveryAttempts++
        Log.i(TAG, "rebuilding the stream at ${codedW}x$codedH (attempt $recoveryAttempts)")
        if (switchStream(width, height, codedW, codedH, restoreOnFail = false)) {
            handler.removeCallbacks(reconfigureTick)
            reconfigureAttempts = 0
        } else {
            scheduleRecovery()
        }
    }

    /**
     * Builds a new encoder at the new shape and moves the existing virtual display onto it.
     *
     * Android 14 allows one createVirtualDisplay() call per projection, so the virtual display
     * is resized and given a new surface instead of being recreated. The projection token and
     * the user's consent stay valid.
     *
     * Order matters. The new encoder starts first, then the display is resized and moved to
     * the new surface, and only then is the old encoder released: a virtual display whose
     * surface is released first stops the whole projection. When [restoreOnFail] is true the
     * old encoder is still healthy, so the display goes back to it if the switch fails.
     *
     * Every failure is reported back to the caller. Nothing here ends the cast.
     */
    private fun switchStream(
        newDisplayWidth: Int,
        newDisplayHeight: Int,
        newWidth: Int,
        newHeight: Int,
        restoreOnFail: Boolean
    ): Boolean {
        val display = virtualDisplay ?: return false
        reconfiguring = true

        // Queued frames describe the old geometry, which the desktop is about to forget.
        Link.flushVideoFrames()
        val previous = encoder
        val previousSurface = if (restoreOnFail) previous?.inputSurface else null

        // The new encoder is prepared first. Its CONFIG is held back until the display can
        // feed it, so the desktop never hears about a shape that does not arrive.
        pendingCsd.set(null)
        val next = createEncoder(newWidth, newHeight)
        pendingEncoder = next
        val error = next.start()
        val surface = next.inputSurface
        if (error != null || surface == null || next.hasFailed()) {
            pendingEncoder = null
            pendingCsd.set(null)
            try {
                next.stop()
            } catch (_: Throwable) {
            }
            Log.w(TAG, "encoder for ${newWidth}x$newHeight did not start: ${error ?: "no surface"}")
            reconfiguring = false
            return false
        }

        try {
            display.resize(newWidth, newHeight, displayDensity)
            display.setSurface(surface)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot move the display to ${newWidth}x$newHeight", t)
            if (restoreOnFail) restoreDisplay(display, previousSurface)
            pendingEncoder = null
            pendingCsd.set(null)
            try {
                next.stop()
            } catch (_: Throwable) {
            }
            reconfiguring = false
            return false
        }

        if (next.hasFailed() || !CastState.casting) {
            Log.w(TAG, "new encoder failed while switching to ${newWidth}x$newHeight")
            if (restoreOnFail) restoreDisplay(display, previousSurface)
            pendingEncoder = null
            pendingCsd.set(null)
            try {
                next.stop()
            } catch (_: Throwable) {
            }
            reconfiguring = false
            return false
        }

        // The display renders into the new encoder now. Its CONFIG goes out before any frame
        // at the new shape, because the queue is first in first out.
        val csd = pendingCsd.getAndSet(null)
        if (csd != null && csd.isNotEmpty()) {
            onCodecConfig(csd, newWidth, newHeight)
        }
        encoder = next
        pendingEncoder = null
        codedWidth = newWidth
        codedHeight = newHeight
        CastState.width = newWidth
        CastState.height = newHeight
        displayWidth = newDisplayWidth
        displayHeight = newDisplayHeight

        // The display no longer uses the old surface, so the old codec may go once the
        // transport writer has finished the frame it was sending from it.
        retireEncoder(previous)

        reconfiguring = false
        updateNotification()
        Log.i(TAG, "stream is now ${newWidth}x$newHeight for display ${newDisplayWidth}x$newDisplayHeight")
        return true
    }

    /**
     * Stops an encoder that is no longer live. The transport writer may still be sending a
     * buffer that belongs to this codec, so the wait happens on a helper thread and the
     * main thread stays free for the display callbacks.
     */
    private fun retireEncoder(previous: VideoEncoder?) {
        if (previous == null) return
        Thread({
            try {
                val deadline = SystemClock.elapsedRealtime() + 2000
                while (Link.isWritingVideo() && SystemClock.elapsedRealtime() < deadline) {
                    try {
                        Thread.sleep(5)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            } catch (_: Throwable) {
            }
            try {
                previous.stop()
            } catch (t: Throwable) {
                Log.w(TAG, "old encoder stop failed", t)
            }
        }, "backstop-encoder-retire").apply { isDaemon = true }.start()
    }

    /** Puts the display back on the previous size and surface after a failed switch. */
    private fun restoreDisplay(display: VirtualDisplay, surface: Surface?) {
        if (surface == null) return
        try {
            display.resize(codedWidth, codedHeight, displayDensity)
            display.setSurface(surface)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot restore the previous geometry", t)
        }
    }

    private fun getResultData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    private fun onCodecConfig(csd: ByteArray, width: Int, height: Int) {
        if (csd.isEmpty()) return
        Link.sendMessage(
            Protocol.MSG_CONFIG,
            Protocol.configPayload(width, height, codedFps, codedBitrate, csd)
        )
    }

    private fun onEncodedFrame(
        seq: Int,
        keyframe: Boolean,
        ptsUs: Long,
        buffer: ByteBuffer,
        length: Int,
        release: () -> Unit,
        width: Int,
        height: Int
    ) {
        if (!CastState.casting) {
            release()
            return
        }
        lastLiveFrameAt.set(SystemClock.elapsedRealtime())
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
            seq, flags, ptsUs, width, height, length, crc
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
        // The encoder calls this from its own thread; teardown belongs to the main thread.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            finishCasting(message)
        } else {
            handler.post { finishCasting(message) }
        }
    }

    private fun finishCasting(reason: String) {
        if (finishing) return
        finishing = true
        stopWatchingDisplay()
        handler.removeCallbacks(recoveryTick)
        recoveryScheduled = false
        recoveryAttempts = 0
        lastEncoderError = null
        reconfiguring = false
        reconfigureAttempts = 0
        reportedDisplaySize = null
        handler.removeCallbacks(statsTick)

        val wasCasting = CastState.casting
        // The phone UI shows why the last session ended, so a stop by Android is visible.
        if (wasCasting) CastState.lastError = reason
        // Stop accepting frames, drop the queued ones and let the writer finish the frame
        // it is sending. Only then may the codec release its output buffers.
        CastState.casting = false
        Link.flushVideoFrames()
        if (wasCasting) {
            Link.sendMessage(Protocol.MSG_STOP, Protocol.stopPayload(0, 0))
        }

        val videoEncoder = encoder
        encoder = null
        pendingEncoder = null
        pendingCsd.set(null)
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

    private fun updateNotification() {
        try {
            startForegroundInternal()
        } catch (t: Throwable) {
            Log.w(TAG, "notification update failed", t)
        }
    }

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
