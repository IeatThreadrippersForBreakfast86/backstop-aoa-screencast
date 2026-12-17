package org.backstop.aoascreencast

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Wire protocol shared with the Lubuntu desktop application.
 * All integers are little endian. See docs/PROTOCOL.md for the full description.
 */
object Protocol {

    const val MAGIC = 0xCA57
    const val VERSION = 1
    const val HEADER_SIZE = 16
    const val MAX_PAYLOAD = 8 * 1024 * 1024

    // Message types.
    const val MSG_HELLO = 1
    const val MSG_HELLO_ACK = 2
    const val MSG_CONFIG = 3
    const val MSG_VIDEO = 4
    const val MSG_STATS = 5
    const val MSG_STOP = 6
    const val MSG_PING = 7
    const val MSG_PONG = 8
    const val MSG_KEYFRAME_REQUEST = 9
    const val MSG_SET_BITRATE = 10
    const val MSG_HEARTBEAT = 11

    // Video payload flags.
    const val VIDEO_FLAG_KEYFRAME = 1

    // u32 seq, u8 flags, u8[3] reserved, u64 captureTs, u16 w, u16 h, u32 dataLen, u32 crc32
    const val VIDEO_HEADER_SIZE = 28

    fun header(type: Int, payloadLen: Int, timestampUs: Long): ByteArray {
        val b = ByteArray(HEADER_SIZE)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(MAGIC.toShort())
        bb.put(VERSION.toByte())
        bb.put(type.toByte())
        bb.putInt(payloadLen)
        bb.putLong(timestampUs)
        return b
    }

    fun buildMessage(type: Int, payload: ByteArray): ByteArray {
        val nowUs = System.nanoTime() / 1000L
        val out = ByteArray(HEADER_SIZE + payload.size)
        System.arraycopy(header(type, payload.size, nowUs), 0, out, 0, HEADER_SIZE)
        System.arraycopy(payload, 0, out, HEADER_SIZE, payload.size)
        return out
    }

    fun videoHeader(
        seq: Int,
        flags: Int,
        captureTsUs: Long,
        width: Int,
        height: Int,
        dataLen: Int,
        crc: Int
    ): ByteArray {
        val b = ByteArray(VIDEO_HEADER_SIZE)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(seq)
        bb.put(flags.toByte())
        bb.put(0)
        bb.put(0)
        bb.put(0)
        bb.putLong(captureTsUs)
        bb.putShort(width.toShort())
        bb.putShort(height.toShort())
        bb.putInt(dataLen)
        bb.putInt(crc)
        return b
    }

    /** CRC32 of a byte buffer region. The buffer position and limit are restored. */
    fun crc32Of(buffer: ByteBuffer, length: Int): Int {
        val crc = CRC32()
        val dup = buffer.duplicate()
        dup.position(0)
        dup.limit(length)
        crc.update(dup)
        return crc.value.toInt()
    }

    fun configPayload(width: Int, height: Int, fps: Int, bitrate: Int, csd: ByteArray): ByteArray {
        val b = ByteArray(20 + csd.size)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(width)
        bb.putInt(height)
        bb.putInt(fps)
        bb.putInt(bitrate)
        bb.putInt(csd.size)
        bb.put(csd)
        return b
    }

    fun statsPayload(
        framesSent: Int,
        framesDropped: Int,
        kbps: Int,
        encodeUsAvg: Int,
        queueDepth: Int,
        usbWriteUsAvg: Int
    ): ByteArray {
        val b = ByteArray(24)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(framesSent)
        bb.putInt(framesDropped)
        bb.putInt(kbps)
        bb.putInt(encodeUsAvg)
        bb.putInt(queueDepth)
        bb.putInt(usbWriteUsAvg)
        return b
    }

    fun stopPayload(reason: Int, value: Int): ByteArray {
        val b = ByteArray(8)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(reason.toByte())
        bb.put(0)
        bb.put(0)
        bb.put(0)
        bb.putInt(value)
        return b
    }

    fun helloAckPayload(displayW: Int, displayH: Int, deviceName: String, appVersion: String): ByteArray {
        val b = ByteArray(108)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(VERSION.toShort())
        bb.put(android.os.Build.VERSION.SDK_INT.toByte())
        bb.put(0)
        bb.putInt(displayW)
        bb.putInt(displayH)
        putFixedString(bb, deviceName, 64)
        putFixedString(bb, appVersion, 32)
        return b
    }

    /** Writes a UTF-8 string into a fixed field, zero padded, always NUL terminated. */
    fun putFixedString(bb: ByteBuffer, value: String, fieldLen: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val n = minOf(bytes.size, fieldLen - 1)
        bb.put(bytes, 0, n)
        for (i in n until fieldLen) bb.put(0)
    }

    fun readFixedString(b: ByteArray, offset: Int, fieldLen: Int): String {
        var end = offset
        val limit = offset + fieldLen
        while (end < limit && b[end].toInt() != 0) end++
        return String(b, offset, end - offset, Charsets.UTF_8)
    }

    fun le32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    fun le64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }
}
