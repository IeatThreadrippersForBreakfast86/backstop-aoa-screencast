package org.backstop.aoascreencast

/** Live state of the casting session, written by CaptureService and read by the UI. */
object CastState {
    @Volatile var casting: Boolean = false
    @Volatile var width: Int = 0
    @Volatile var height: Int = 0
    @Volatile var fps: Int = 0
    @Volatile var bitrate: Int = 0
    @Volatile var framesSent: Int = 0
    @Volatile var framesDropped: Int = 0
    @Volatile var measuredKbps: Int = 0
    @Volatile var encodeUsAvg: Int = 0
    @Volatile var queueDepth: Int = 0
    @Volatile var crcErrors: Int = 0
    @Volatile var startedAtMs: Long = 0
    @Volatile var lastError: String? = null

    fun reset() {
        casting = false
        width = 0
        height = 0
        fps = 0
        bitrate = 0
        framesSent = 0
        framesDropped = 0
        measuredKbps = 0
        encodeUsAvg = 0
        queueDepth = 0
        crcErrors = 0
        startedAtMs = 0
    }

    fun begin(width: Int, height: Int, fps: Int, bitrate: Int) {
        reset()
        this.width = width
        this.height = height
        this.fps = fps
        this.bitrate = bitrate
        startedAtMs = System.currentTimeMillis()
        casting = true
    }
}
