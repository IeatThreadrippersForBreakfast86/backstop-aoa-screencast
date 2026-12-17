package org.backstop.aoascreencast

import android.app.Activity
import android.content.Context
import android.hardware.usb.UsbAccessory
import android.os.Build
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Process wide handle on the AOA link. The transport is created once by BackstopApp so
 * that the UI always shows the real state of the accessory, even before casting starts.
 */
object Link {

    const val APP_VERSION = "1.2.0"

    private var transport: AoaTransport? = null
    private var appContext: Context? = null
    private val controlListeners = CopyOnWriteArrayList<(Int, ByteArray) -> Unit>()
    private val stateListeners =
        CopyOnWriteArrayList<(AoaTransport.State, String) -> Unit>()

    @Synchronized
    fun init(context: Context) {
        if (transport != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val t = AoaTransport(ctx)
        t.listener = object : AoaTransport.Listener {
            override fun onStateChanged(state: AoaTransport.State, detail: String) {
                if (state == AoaTransport.State.OPEN) sendHelloAck(ctx)
                for (listener in stateListeners) {
                    try {
                        listener(state, detail)
                    } catch (_: Throwable) {
                    }
                }
            }

            override fun onControl(type: Int, payload: ByteArray) {
                if (type == Protocol.MSG_HELLO) sendHelloAck(ctx)
                for (listener in controlListeners) {
                    try {
                        listener(type, payload)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        transport = t
        t.start()
    }

    fun addControlListener(listener: (Int, ByteArray) -> Unit) {
        controlListeners.add(listener)
    }

    fun removeControlListener(listener: (Int, ByteArray) -> Unit) {
        controlListeners.remove(listener)
    }

    /** Called on the transport thread whenever the accessory link changes state. */
    fun addStateListener(listener: (AoaTransport.State, String) -> Unit) {
        stateListeners.add(listener)
    }

    fun removeStateListener(listener: (AoaTransport.State, String) -> Unit) {
        stateListeners.remove(listener)
    }

    /** Drops queued video frames and waits briefly for the frame being written. */
    fun flushVideoFrames() {
        transport?.flushVideoFrames()
    }

    /** True while the transport writer is sending a video frame. */
    fun isWritingVideo(): Boolean = transport?.isWritingVideo() == true

    fun snapshot(): AoaTransport.Snapshot? = transport?.snapshot()

    fun isOpen(): Boolean = snapshot()?.open == true

    fun accessory(): UsbAccessory? = transport?.accessory()

    fun hasPermission(): Boolean = transport?.hasPermission() == true

    fun requestPermission(activity: Activity) {
        transport?.requestPermission(activity)
    }

    fun sendMessage(type: Int, payload: ByteArray): Boolean =
        transport?.sendMessage(type, payload) ?: false

    fun enqueueVideo(prefix: ByteArray, data: ByteBuffer, length: Int, release: () -> Unit) {
        transport?.enqueueVideo(prefix, data, length, release) ?: release()
    }

    /** Replies to the desktop handshake with the device description. No authentication. */
    private fun sendHelloAck(context: Context) {
        val (w, h) = Settings.displaySize(context)
        val name = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val payload = Protocol.helloAckPayload(w, h, name, APP_VERSION)
        transport?.sendMessage(Protocol.MSG_HELLO_ACK, payload)
    }
}
