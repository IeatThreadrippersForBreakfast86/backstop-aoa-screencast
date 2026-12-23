package org.backstop.aoascreencast

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONObject

/**
 * Single-screen phone UI.
 *
 * The interface is a local HTML/CSS/JS page in assets/ui.html. It shows the real state of
 * the USB link and the capture session, and it calls the methods below through the
 * AndroidUi bridge. The page is loaded from the APK, so it needs no network.
 */
class MainActivity : Activity() {

    companion object {
        const val ACTION_USB_PERMISSION = "org.backstop.aoascreencast.USB_PERMISSION"
        private const val REQ_PROJECTION = 1001
        private const val REQ_NOTIFICATIONS = 1002
        private const val BRIDGE_NAME = "AndroidUi"
    }

    private lateinit var webView: WebView
    private var permissionAsked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Link.init(applicationContext)
        showUi()
        handleAccessoryIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAccessoryIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        permissionAsked = false
        webView.onResume()
        askForUsbPermissionIfNeeded()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        webView.removeJavascriptInterface(BRIDGE_NAME)
        webView.destroy()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode == RESULT_OK && data != null) {
            startCasting(resultCode, data)
        } else {
            toast("Screen capture permission denied. Nothing is sent.")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATIONS) {
            // The service still runs if the notification is hidden; nothing else to do.
        }
    }

    // ------------------------------------------------------------------- actions

    private fun handleAccessoryIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) {
            // Android selected this app from the accessory filter, so the system has
            // already granted permission for this accessory. The link opens by itself.
            permissionAsked = true
        }
    }

    private fun askForUsbPermissionIfNeeded() {
        if (permissionAsked) return
        val snapshot = Link.snapshot() ?: return
        if (snapshot.state == AoaTransport.State.NEEDS_PERMISSION) {
            permissionAsked = true
            Link.requestPermission(this)
        }
    }

    private fun onUsbActionClicked() {
        val snapshot = Link.snapshot()
        when {
            snapshot == null || snapshot.state == AoaTransport.State.NO_ACCESSORY ->
                toast("Connect the USB cable to the computer first. The computer app starts accessory mode.")

            snapshot.state == AoaTransport.State.NEEDS_PERMISSION || !Link.hasPermission() -> {
                permissionAsked = true
                Link.requestPermission(this)
            }

            else -> toast("USB accessory is connected. Unplug the cable to disconnect.")
        }
    }

    private fun onStartClicked() {
        val snapshot = Link.snapshot()
        if (snapshot == null || snapshot.state == AoaTransport.State.NO_ACCESSORY) {
            toast("Connect the USB cable to the laptop first.")
            return
        }
        if (snapshot.state == AoaTransport.State.NEEDS_PERMISSION || !Link.hasPermission()) {
            Link.requestPermission(this)
            toast("Allow Backstop AOA Screencast to use the USB accessory, then press Start Casting.")
            return
        }
        if (!snapshot.open) {
            toast("The USB link is opening. Try again in a moment.")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                REQ_NOTIFICATIONS
            )
        }
        if (CastState.casting) return
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(manager.createScreenCaptureIntent(), REQ_PROJECTION)
    }

    private fun startCasting(resultCode: Int, data: Intent) {
        val (displayWidth, displayHeight) = Settings.displaySize(this)
        val resIndex = Settings.loadInt(this, "resolution", Settings.DEFAULT_RESOLUTION)
            .coerceIn(0, Settings.resolutionLabels.size - 1)
        val longEdge = Settings.resolutionLongEdges[resIndex]
        val (width, height) = Settings.codedSize(displayWidth, displayHeight, longEdge)
        val fpsIndex = Settings.loadInt(this, "fps", Settings.DEFAULT_FPS)
            .coerceIn(0, Settings.fpsLabels.size - 1)
        val fps = Settings.fpsValues[fpsIndex]
        val bitrateIndex = Settings.loadInt(this, "bitrate", Settings.DEFAULT_BITRATE)
            .coerceIn(0, Settings.bitrateLabels.size - 1)
        val bitrate = Settings.bitrateValues[bitrateIndex]

        CastState.lastError = null
        val intent = Intent(this, CaptureService::class.java)
            .setAction(CaptureService.ACTION_START)
            .putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            .putExtra(CaptureService.EXTRA_WIDTH, width)
            .putExtra(CaptureService.EXTRA_HEIGHT, height)
            .putExtra(CaptureService.EXTRA_FPS, fps)
            .putExtra(CaptureService.EXTRA_BITRATE, bitrate)
            .putExtra(CaptureService.EXTRA_LONG_EDGE, longEdge)
        startForegroundService(intent)
    }

    private fun onStopClicked() {
        startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
    }

    // ----------------------------------------------------------------------- UI

    @SuppressLint("SetJavaScriptEnabled")
    private fun showUi() {
        webView = WebView(this).apply {
            setBackgroundColor(getColor(R.color.background))
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.mediaPlaybackRequiresUserGesture = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = true
            }
            addJavascriptInterface(UiBridge(), BRIDGE_NAME)
            loadUrl("file:///android_asset/ui.html")
        }

        val root = FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(getColor(R.color.background))
        }
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
    }

    /** Methods that the local UI page calls. Every call runs on the main thread. */
    private inner class UiBridge {
        @JavascriptInterface
        fun getState(): String = buildStateJson()

        @JavascriptInterface
        fun startCast() {
            runOnUiThread { onStartClicked() }
        }

        @JavascriptInterface
        fun stopCast() {
            runOnUiThread { onStopClicked() }
        }

        @JavascriptInterface
        fun usbAction() {
            runOnUiThread { onUsbActionClicked() }
        }

        @JavascriptInterface
        fun setProfile(resolution: Int, fps: Int, bitrate: Int) {
            runOnUiThread {
                Settings.saveInt(
                    this@MainActivity,
                    "resolution",
                    resolution.coerceIn(0, Settings.resolutionLabels.size - 1)
                )
                Settings.saveInt(
                    this@MainActivity,
                    "fps",
                    fps.coerceIn(0, Settings.fpsLabels.size - 1)
                )
                Settings.saveInt(
                    this@MainActivity,
                    "bitrate",
                    bitrate.coerceIn(0, Settings.bitrateLabels.size - 1)
                )
            }
        }
    }

    private fun buildStateJson(): String {
        val snapshot = Link.snapshot()
        val state = snapshot?.state ?: AoaTransport.State.NO_ACCESSORY
        val casting = CastState.casting
        val elapsedSec = if (casting && CastState.startedAtMs > 0) {
            ((System.currentTimeMillis() - CastState.startedAtMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }
        val resIndex = Settings.loadInt(this, "resolution", Settings.DEFAULT_RESOLUTION)
            .coerceIn(0, Settings.resolutionLabels.size - 1)
        val fpsIndex = Settings.loadInt(this, "fps", Settings.DEFAULT_FPS)
            .coerceIn(0, Settings.fpsLabels.size - 1)
        val bitrateIndex = Settings.loadInt(this, "bitrate", Settings.DEFAULT_BITRATE)
            .coerceIn(0, Settings.bitrateLabels.size - 1)

        val json = JSONObject()
        json.put("version", Link.APP_VERSION)
        json.put("usb", state.name)
        json.put("open", snapshot?.open == true)
        json.put("accessory", snapshot?.accessoryLabel ?: "")
        json.put("detail", snapshot?.detail ?: "")
        json.put("casting", casting)
        json.put("width", CastState.width)
        json.put("height", CastState.height)
        json.put("fps", CastState.fps)
        json.put("bitrate", CastState.bitrate)
        json.put("framesSent", CastState.framesSent)
        json.put("framesDropped", CastState.framesDropped)
        json.put("kbps", CastState.measuredKbps)
        json.put("encodeMs", CastState.encodeUsAvg / 1000.0)
        json.put("queueDepth", CastState.queueDepth)
        json.put("elapsedSec", elapsedSec)
        json.put("error", CastState.lastError ?: "")
        json.put("res", resIndex)
        json.put("fpsIdx", fpsIndex)
        json.put("bitrateIdx", bitrateIndex)
        return json.toString()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
