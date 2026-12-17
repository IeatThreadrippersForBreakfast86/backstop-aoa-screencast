package org.backstop.aoascreencast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware H.264 encoder fed by a Surface from MediaProjection.
 *
 * Output buffers are handed to [onFrame] together with a release callback. The transport
 * calls that callback when the frame has been written (or dropped), so no encoded frame
 * is ever copied or leaked.
 */
class VideoEncoder(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val bitrate: Int,
    private val onCsd: (ByteArray) -> Unit,
    private val onFrame: (
        seq: Int,
        keyframe: Boolean,
        ptsUs: Long,
        buffer: ByteBuffer,
        length: Int,
        release: () -> Unit
    ) -> Unit,
    private val onError: (String) -> Unit
) {

    private var codec: MediaCodec? = null
    private var drainThread: Thread? = null
    private val running = AtomicBoolean(false)
    private val errorOnce = AtomicBoolean(false)

    var inputSurface: Surface? = null
        private set

    /** True once the encoder reported an error. */
    fun hasFailed(): Boolean = errorOnce.get()

    private fun notifyError(message: String) {
        if (errorOnce.compareAndSet(false, true)) onError(message)
    }

    /** Returns null on success or a human readable error. */
    fun start(): String? {
        return try {
            val codecName = chooseEncoder() ?: return "No H.264 encoder found on this device"
            val c = MediaCodec.createByCodecName(codecName)
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            format.setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            )
            if (Build.VERSION.SDK_INT >= 29) {
                // No B frames, and repeat SPS/PPS on every keyframe so the desktop can
                // start decoding at any keyframe.
                try {
                    format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                } catch (_: Throwable) {
                }
                try {
                    format.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                } catch (_: Throwable) {
                }
            }
            if (Build.VERSION.SDK_INT >= 30) {
                // Lowest possible pipeline latency from the codec.
                try {
                    format.setInteger(MediaFormat.KEY_LATENCY, 1)
                } catch (_: Throwable) {
                }
            }
            try {
                format.setInteger(MediaFormat.KEY_PRIORITY, 0)
            } catch (_: Throwable) {
            }
            try {
                format.setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            } catch (_: Throwable) {
            }

            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = c.createInputSurface()
            c.start()
            codec = c
            running.set(true)
            drainThread = Thread({ drain(c) }, "backstop-encoder").apply {
                priority = Thread.NORM_PRIORITY + 2
                start()
            }
            Log.i(TAG, "encoder started: $codecName ${width}x$height @ $fps fps")
            null
        } catch (t: Throwable) {
            release()
            "Encoder start failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun stop() {
        running.set(false)
        drainThread?.interrupt()
        try {
            drainThread?.join(500)
        } catch (_: InterruptedException) {
        }
        drainThread = null
        release()
    }

    fun requestKeyFrame() {
        try {
            val params = Bundle()
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            codec?.setParameters(params)
        } catch (t: Throwable) {
            Log.w(TAG, "requestKeyFrame failed", t)
        }
    }

    fun setBitrate(bps: Int) {
        try {
            val params = Bundle()
            params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps)
            codec?.setParameters(params)
        } catch (t: Throwable) {
            Log.w(TAG, "setBitrate failed", t)
        }
    }

    private fun release() {
        val surface = inputSurface
        inputSurface = null
        try {
            surface?.release()
        } catch (_: Throwable) {
        }
        val c = codec
        codec = null
        try {
            c?.stop()
        } catch (_: Throwable) {
        }
        try {
            c?.release()
        } catch (_: Throwable) {
        }
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var sequence = 0
        while (running.get()) {
            val index = try {
                c.dequeueOutputBuffer(info, 10_000)
            } catch (t: Throwable) {
                if (running.get()) notifyError("Encoder failed: ${t.javaClass.simpleName}: ${t.message}")
                break
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val csd = readCsd(c.outputFormat)
                    if (csd != null) onCsd(csd)
                }

                index >= 0 -> {
                    if (info.size <= 0) {
                        c.releaseOutputBuffer(index, false)
                        continue
                    }
                    val buffer = try {
                        c.getOutputBuffer(index)
                    } catch (_: Throwable) {
                        null
                    }
                    if (buffer == null) {
                        c.releaseOutputBuffer(index, false)
                        continue
                    }
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val slice = buffer.slice()
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (isConfig) {
                        val csd = ByteArray(info.size)
                        slice.get(csd)
                        onCsd(csd)
                        c.releaseOutputBuffer(index, false)
                    } else {
                        val keyframe = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        val released = AtomicBoolean(false)
                        val release = {
                            if (released.compareAndSet(false, true)) {
                                try {
                                    c.releaseOutputBuffer(index, false)
                                } catch (_: Throwable) {
                                }
                            }
                        }
                        try {
                            onFrame(sequence, keyframe, info.presentationTimeUs, slice, info.size, release)
                        } catch (t: Throwable) {
                            release()
                            notifyError("Frame dispatch failed: ${t.message}")
                        }
                        sequence++
                    }
                }
            }
        }
    }

    private fun readCsd(format: MediaFormat): ByteArray? {
        val parts = ArrayList<ByteArray>(2)
        for (key in CSD_KEYS) {
            val buffer = try {
                format.getByteBuffer(key)
            } catch (_: Throwable) {
                null
            } ?: continue
            buffer.position(0)
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            if (bytes.isNotEmpty()) parts.add(bytes)
        }
        if (parts.isEmpty()) return null
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (part in parts) {
            System.arraycopy(part, 0, out, offset, part.size)
            offset += part.size
        }
        return out
    }

    private fun chooseEncoder(): String? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        var fallback: String? = null
        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }) continue
            val caps = try {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            } catch (_: Throwable) {
                continue
            }
            if (!caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)) continue
            if (Build.VERSION.SDK_INT >= 29 && info.isHardwareAccelerated) return info.name
            if (fallback == null) fallback = info.name
        }
        return fallback
    }

    companion object {
        private const val TAG = "BackstopEncoder"
        private val CSD_KEYS = arrayOf("csd-0", "csd-1")
    }
}
