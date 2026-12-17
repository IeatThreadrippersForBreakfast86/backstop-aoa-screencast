package org.backstop.aoascreencast

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * AOA 2.0 transport.
 *
 * The laptop is the USB host and the phone is the USB device. The laptop switches the
 * phone into accessory mode, Android then hands this app a [UsbAccessory]. Opening it
 * gives one bulk IN endpoint (host to phone) and one bulk OUT endpoint (phone to host),
 * exposed as a single read/write file descriptor.
 *
 * One watcher thread detects attachment, detachment and permission changes. One reader
 * thread parses control messages. One writer thread drains a bounded queue so that a
 * slow USB link never blocks the encoder.
 */
class AoaTransport(private val appContext: Context) {

    enum class State { NO_ACCESSORY, NEEDS_PERMISSION, OPEN, CLOSED, ERROR }

    interface Listener {
        fun onStateChanged(state: State, detail: String)
        fun onControl(type: Int, payload: ByteArray)
    }

    data class Snapshot(
        val state: State,
        val detail: String,
        val accessoryLabel: String,
        val open: Boolean,
        val bytesSent: Long,
        val framesQueued: Long,
        val framesDropped: Long,
        val queueDepth: Int,
        val writeUsAvg: Int
    )

    @Volatile var listener: Listener? = null

    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager

    @Volatile private var state = State.NO_ACCESSORY
    @Volatile private var detail = "No USB accessory"
    @Volatile private var currentAccessory: UsbAccessory? = null
    @Volatile private var open = false

    private val running = AtomicBoolean(false)
    private val queue = LinkedBlockingQueue<OutPacket>(32)
    private val bytesSent = AtomicLong(0)
    private val framesQueued = AtomicLong(0)
    private val framesDropped = AtomicLong(0)
    private val writeUsAvg = AtomicLong(0)

    // UsbManager.openAccessory() returns a ParcelFileDescriptor on every API level Backstop AOA Screencast
    // supports (26..35). Both directions use the same descriptor, so each stream gets a dup.
    @Volatile private var descriptor: ParcelFileDescriptor? = null
    @Volatile private var writingVideo = false
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null

    private var watcher: Thread? = null
    private var reader: Thread? = null
    private var writer: Thread? = null

    private var rxBuffer = ByteArray(64 * 1024)
    private var rxLength = 0

    private sealed class OutPacket {
        class Message(val bytes: ByteArray) : OutPacket()
        class Video(
            val prefix: ByteArray,
            val data: ByteBuffer,
            val length: Int,
            val release: () -> Unit
        ) : OutPacket()
    }

    // ---------------------------------------------------------------- public API

    fun start() {
        if (!running.compareAndSet(false, true)) return
        watcher = Thread({ watchLoop() }, "backstop-usb-watch").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        watcher?.interrupt()
        closeLink("Transport stopped")
    }

    fun accessory(): UsbAccessory? = currentAccessory

    fun hasPermission(): Boolean {
        val acc = currentAccessory ?: return false
        return usbManager.hasPermission(acc)
    }

    fun snapshot(): Snapshot = Snapshot(
        state = state,
        detail = detail,
        accessoryLabel = currentAccessory?.let { "${it.manufacturer} ${it.model}".trim() } ?: "",
        open = open,
        bytesSent = bytesSent.get(),
        framesQueued = framesQueued.get(),
        framesDropped = framesDropped.get(),
        queueDepth = queue.size,
        writeUsAvg = writeUsAvg.get().toInt()
    )

    /** Shows the Android system "allow this accessory" dialog. Ignored if already granted. */
    fun requestPermission(activity: Activity) {
        val acc = currentAccessory ?: return
        if (usbManager.hasPermission(acc)) return
        val intent = Intent(MainActivity.ACTION_USB_PERMISSION).setPackage(activity.packageName)
        val flags = if (Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pending = PendingIntent.getBroadcast(activity, 0, intent, flags)
        try {
            usbManager.requestPermission(acc, pending)
        } catch (t: Throwable) {
            Log.w(TAG, "requestPermission failed", t)
        }
    }

    fun sendMessage(type: Int, payload: ByteArray): Boolean {
        if (!open) return false
        val bytes = Protocol.buildMessage(type, payload)
        return try {
            queue.offer(OutPacket.Message(bytes), 100, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            false
        }
    }

    /** True while the writer thread is sending a video frame from an encoder buffer. */
    fun isWritingVideo(): Boolean = writingVideo

    /**
     * Drops every queued video frame and waits until the writer is no longer touching an
     * encoded buffer. Called before the codec is released, so no buffer can outlive it.
     */
    fun flushVideoFrames(timeoutMs: Long = 800) {
        val kept = ArrayList<OutPacket>(queue.size + 2)
        while (true) {
            val packet = queue.poll() ?: break
            if (packet is OutPacket.Video) {
                try {
                    packet.release()
                } catch (_: Throwable) {
                }
            } else {
                kept.add(packet)
            }
        }
        for (packet in kept) queue.offer(packet)
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (writingVideo && SystemClock.elapsedRealtime() < deadline) {
            try {
                Thread.sleep(2)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    /**
     * Queues one encoded frame. The transport owns [release] and calls it exactly once,
     * either after the write or immediately when the frame is dropped.
     */
    fun enqueueVideo(prefix: ByteArray, data: ByteBuffer, length: Int, release: () -> Unit): Boolean {
        if (!open) {
            release()
            framesDropped.incrementAndGet()
            return false
        }
        if (!queue.offer(OutPacket.Video(prefix, data, length, release))) {
            release()
            framesDropped.incrementAndGet()
            return false
        }
        framesQueued.incrementAndGet()
        return true
    }

    // ------------------------------------------------------------- accessory state

    private fun watchLoop() {
        while (running.get()) {
            try {
                val list = usbManager.accessoryList
                val acc = if (list != null && list.isNotEmpty()) list[0] else null
                if (acc == null) {
                    if (open) closeLink("USB accessory detached")
                    currentAccessory = null
                    if (state != State.NO_ACCESSORY) {
                        setState(State.NO_ACCESSORY, "No USB accessory. Connect the USB cable.")
                    }
                } else {
                    currentAccessory = acc
                    if (!usbManager.hasPermission(acc)) {
                        if (open) closeLink("USB permission lost")
                        if (state != State.NEEDS_PERMISSION) {
                            setState(State.NEEDS_PERMISSION, "Waiting for Android USB permission")
                        }
                    } else if (!open) {
                        openLink(acc)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "accessory scan failed", t)
                setState(State.ERROR, "USB scan failed: ${t.message}")
            }
            try {
                Thread.sleep(700)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    @Synchronized
    private fun openLink(acc: UsbAccessory) {
        if (open) return
        var pfd: ParcelFileDescriptor? = null
        try {
            pfd = usbManager.openAccessory(acc)
            if (pfd == null) {
                setState(State.ERROR, "openAccessory() returned null")
                return
            }
            val fd = pfd.fileDescriptor
            val inPfd = ParcelFileDescriptor.dup(fd)
            val outPfd = ParcelFileDescriptor.dup(fd)
            val inStream = ParcelFileDescriptor.AutoCloseInputStream(inPfd)
            val outStream = ParcelFileDescriptor.AutoCloseOutputStream(outPfd)

            descriptor = pfd
            input = inStream
            output = outStream
            rxLength = 0
            bytesSent.set(0)
            framesQueued.set(0)
            framesDropped.set(0)
            writeUsAvg.set(0)
            queue.clear()
            open = true

            startReader(inStream)
            startWriter(outStream)
            setState(State.OPEN, "Accessory open: ${acc.manufacturer} ${acc.model}".trim())
        } catch (t: Throwable) {
            open = false
            try {
                input?.close()
            } catch (_: Throwable) {
            }
            try {
                output?.close()
            } catch (_: Throwable) {
            }
            try {
                pfd?.close()
            } catch (_: Throwable) {
            }
            input = null
            output = null
            descriptor = null
            setState(State.ERROR, "Cannot open accessory: ${t.javaClass.simpleName}: ${t.message}")
            Log.w(TAG, "openLink failed", t)
        }
    }

    @Synchronized
    private fun closeLink(reason: String) {
        if (!open && descriptor == null) return
        open = false
        try {
            input?.close()
        } catch (_: Throwable) {
        }
        try {
            output?.close()
        } catch (_: Throwable) {
        }
        try {
            descriptor?.close()
        } catch (_: Throwable) {
        }
        input = null
        output = null
        descriptor = null
        drainQueue()
        val current = Thread.currentThread()
        val r = reader
        val w = writer
        reader = null
        writer = null
        r?.interrupt()
        w?.interrupt()
        // Give both threads a moment to leave their read/write call on the closed handle.
        if (r != null && r !== current) {
            try {
                r.join(300)
            } catch (_: InterruptedException) {
            }
        }
        if (w != null && w !== current) {
            try {
                w.join(300)
            } catch (_: InterruptedException) {
            }
        }
        setState(State.CLOSED, reason)
    }

    private fun drainQueue() {
        while (true) {
            val packet = queue.poll() ?: break
            if (packet is OutPacket.Video) {
                try {
                    packet.release()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun setState(newState: State, newDetail: String) {
        state = newState
        detail = newDetail
        listener?.onStateChanged(newState, newDetail)
    }

    // --------------------------------------------------------------- reader thread

    private fun startReader(stream: InputStream) {
        reader = Thread({
            val chunk = ByteArray(64 * 1024)
            try {
                while (open && running.get()) {
                    val n = stream.read(chunk)
                    if (n < 0) {
                        closeLink("Host closed the accessory link")
                        break
                    }
                    if (n > 0) feed(chunk, n)
                }
            } catch (t: Throwable) {
                if (open) closeLink("USB read failed: ${t.javaClass.simpleName}")
            }
        }, "backstop-usb-reader").apply {
            isDaemon = true
            start()
        }
    }

    private fun feed(buffer: ByteArray, count: Int) {
        if (rxLength + count > rxBuffer.size) {
            var newSize = rxBuffer.size
            while (newSize < rxLength + count) newSize *= 2
            if (newSize > 8 * 1024 * 1024) {
                Log.w(TAG, "receive buffer overflow, dropping stream data")
                rxLength = 0
                return
            }
            rxBuffer = rxBuffer.copyOf(newSize)
        }
        System.arraycopy(buffer, 0, rxBuffer, rxLength, count)
        rxLength += count

        var offset = 0
        while (rxLength - offset >= Protocol.HEADER_SIZE) {
            val magic = (rxBuffer[offset].toInt() and 0xFF) or
                ((rxBuffer[offset + 1].toInt() and 0xFF) shl 8)
            if (magic != Protocol.MAGIC) {
                offset++
                continue
            }
            val version = rxBuffer[offset + 2].toInt() and 0xFF
            val type = rxBuffer[offset + 3].toInt() and 0xFF
            val payloadLen = Protocol.le32(rxBuffer, offset + 4)
            if (version != Protocol.VERSION || payloadLen < 0 || payloadLen > Protocol.MAX_PAYLOAD) {
                offset++
                continue
            }
            if (rxLength - offset - Protocol.HEADER_SIZE < payloadLen) break
            val payload = rxBuffer.copyOfRange(
                offset + Protocol.HEADER_SIZE,
                offset + Protocol.HEADER_SIZE + payloadLen
            )
            offset += Protocol.HEADER_SIZE + payloadLen
            handleControl(type, payload)
        }
        if (offset > 0) {
            System.arraycopy(rxBuffer, offset, rxBuffer, 0, rxLength - offset)
            rxLength -= offset
        }
    }

    private fun handleControl(type: Int, payload: ByteArray) {
        when (type) {
            Protocol.MSG_PING -> {
                if (payload.size >= 8) {
                    val pong = ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    pong.putLong(Protocol.le64(payload, 0))
                    pong.putLong(System.nanoTime() / 1000L)
                    sendMessage(Protocol.MSG_PONG, pong.array())
                }
            }
            Protocol.MSG_HELLO,
            Protocol.MSG_KEYFRAME_REQUEST,
            Protocol.MSG_SET_BITRATE,
            Protocol.MSG_HEARTBEAT -> listener?.onControl(type, payload)
            else -> Log.d(TAG, "ignoring control message type $type")
        }
    }

    // --------------------------------------------------------------- writer thread

    private fun startWriter(stream: OutputStream) {
        writer = Thread({
            while (open && running.get()) {
                val packet = try {
                    queue.poll(200, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    null
                } ?: continue
                try {
                    when (packet) {
                        is OutPacket.Message -> writeAll(stream, packet.bytes)
                        is OutPacket.Video -> {
                            val started = SystemClock.elapsedRealtimeNanos()
                            writingVideo = true
                            try {
                                writeAll(stream, packet.prefix)
                                writeVideo(stream, packet)
                            } finally {
                                writingVideo = false
                            }
                            val us = (SystemClock.elapsedRealtimeNanos() - started) / 1000L
                            val prev = writeUsAvg.get()
                            writeUsAvg.set(if (prev == 0L) us else (prev * 7 + us) / 8)
                        }
                    }
                } catch (t: Throwable) {
                    if (open) closeLink("USB write failed: ${t.javaClass.simpleName}: ${t.message}")
                } finally {
                    if (packet is OutPacket.Video) {
                        try {
                            packet.release()
                        } catch (t: Throwable) {
                            Log.w(TAG, "release failed", t)
                        }
                    }
                }
            }
        }, "backstop-usb-writer").apply {
            isDaemon = true
            start()
        }
    }

    private fun writeAll(stream: OutputStream, bytes: ByteArray) {
        stream.write(bytes)
        stream.flush()
        bytesSent.addAndGet(bytes.size.toLong())
    }

    private fun writeVideo(stream: OutputStream, packet: OutPacket.Video) {
        val staging = ByteArray(minOf(packet.length, 16 * 1024))
        val data = packet.data
        data.position(0)
        data.limit(packet.length)
        var remaining = packet.length
        while (remaining > 0) {
            val n = minOf(remaining, staging.size)
            data.get(staging, 0, n)
            stream.write(staging, 0, n)
            remaining -= n
        }
        stream.flush()
        bytesSent.addAndGet(packet.length.toLong())
    }

    companion object {
        private const val TAG = "BackstopAoa"
    }
}
