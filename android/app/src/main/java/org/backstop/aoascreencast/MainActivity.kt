package org.backstop.aoascreencast

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    companion object {
        const val ACTION_USB_PERMISSION = "org.backstop.aoascreencast.USB_PERMISSION"
        private const val REQ_PROJECTION = 1001
        private const val REQ_NOTIFICATIONS = 1002
    }

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var usbValue: TextView
    private lateinit var linkValue: TextView
    private lateinit var captureValue: TextView
    private lateinit var detailValue: TextView
    private lateinit var outputValue: TextView
    private lateinit var framesValue: TextView
    private lateinit var rateValue: TextView
    private lateinit var latencyValue: TextView
    private lateinit var queueValue: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var resolutionSpinner: Spinner
    private lateinit var fpsSpinner: Spinner
    private lateinit var bitrateSpinner: Spinner

    private var restoring = true
    private var permissionAsked = false

    private val uiTick = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Link.init(applicationContext)
        setContentView(buildUi())
        restoreSelection()
        restoring = false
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
        handler.removeCallbacks(uiTick)
        handler.post(uiTick)
        askForUsbPermissionIfNeeded()
    }

    override fun onPause() {
        handler.removeCallbacks(uiTick)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(uiTick)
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
        val longEdge = Settings.resolutionLongEdges[resolutionSpinner.selectedItemPosition]
        val (width, height) = Settings.codedSize(displayWidth, displayHeight, longEdge)
        val fps = Settings.fpsValues[fpsSpinner.selectedItemPosition]
        val bitrate = Settings.bitrateValues[bitrateSpinner.selectedItemPosition]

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

    private fun refreshUi() {
        val snapshot = Link.snapshot()
        val state = snapshot?.state ?: AoaTransport.State.NO_ACCESSORY
        when (state) {
            AoaTransport.State.NO_ACCESSORY -> {
                usbValue.text = "Not connected"
                usbValue.setTextColor(getColor(R.color.text_secondary))
            }

            AoaTransport.State.NEEDS_PERMISSION -> {
                usbValue.text = "Permission needed"
                usbValue.setTextColor(getColor(R.color.warn))
            }

            AoaTransport.State.OPEN -> {
                val label = snapshot?.accessoryLabel
                usbValue.text = if (label.isNullOrBlank()) "Connected" else "Connected: $label"
                usbValue.setTextColor(getColor(R.color.ok))
            }

            AoaTransport.State.CLOSED -> {
                usbValue.text = "Link closed"
                usbValue.setTextColor(getColor(R.color.warn))
            }

            AoaTransport.State.ERROR -> {
                usbValue.text = "USB error"
                usbValue.setTextColor(getColor(R.color.error))
            }
        }

        linkValue.text = if (snapshot?.open == true) "Open · AOA 2.0" else "Closed"
        linkValue.setTextColor(
            if (snapshot?.open == true) getColor(R.color.ok) else getColor(R.color.text_secondary)
        )

        captureValue.text = if (CastState.casting) {
            "${CastState.width}×${CastState.height} @ ${CastState.fps} fps"
        } else {
            "Idle"
        }
        captureValue.setTextColor(
            if (CastState.casting) getColor(R.color.ok) else getColor(R.color.text_secondary)
        )

        val detail = CastState.lastError
            ?: snapshot?.detail
            ?: "Waiting for the USB accessory"
        detailValue.text = detail

        outputValue.text = if (CastState.casting) {
            "${CastState.width}×${CastState.height} · ${CastState.fps} fps · ${CastState.bitrate / 1_000_000} Mbit/s"
        } else {
            "—"
        }
        framesValue.text = if (CastState.casting) {
            "${CastState.framesSent} sent · ${CastState.framesDropped} dropped"
        } else {
            "—"
        }
        rateValue.text = if (CastState.casting) {
            String.format("%.1f Mbit/s", CastState.measuredKbps / 1000.0)
        } else {
            "—"
        }
        latencyValue.text = if (CastState.casting) {
            String.format("%.1f ms", CastState.encodeUsAvg / 1000.0)
        } else {
            "—"
        }
        queueValue.text = if (CastState.casting) "${CastState.queueDepth}" else "—"

        startButton.isEnabled = !CastState.casting
        startButton.alpha = if (CastState.casting) 0.4f else 1f
        stopButton.isEnabled = CastState.casting
        stopButton.alpha = if (CastState.casting) 1f else 0.4f
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.background))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(26), dp(20), dp(30))
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Backstop AOA Screencast"
            setTextColor(getColor(R.color.text_primary))
            textSize = 28f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "USB screen mirroring · AOA 2.0 · v${Link.APP_VERSION}"
            setTextColor(getColor(R.color.text_secondary))
            textSize = 13f
            setPadding(0, dp(2), 0, dp(18))
        })

        val statusCard = card()
        root.addView(statusCard, cardParams())
        statusCard.addView(sectionTitle("Connection"))
        usbValue = addRow(statusCard, "USB accessory")
        linkValue = addRow(statusCard, "Link")
        captureValue = addRow(statusCard, "Capture")
        detailValue = TextView(this).apply {
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        }
        statusCard.addView(detailValue)

        val settingsCard = card()
        root.addView(settingsCard, cardParams())
        settingsCard.addView(sectionTitle("Stream settings"))
        resolutionSpinner = addSpinner(settingsCard, "Resolution", Settings.resolutionLabels)
        fpsSpinner = addSpinner(settingsCard, "Frame rate", Settings.fpsLabels)
        bitrateSpinner = addSpinner(settingsCard, "Bitrate", Settings.bitrateLabels)

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, dp(16))
        }
        startButton = Button(this).apply {
            text = "Start Casting"
            setAllCaps(false)
            textSize = 15f
            setTextColor(Color.BLACK)
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.accent))
            setOnClickListener { onStartClicked() }
        }
        stopButton = Button(this).apply {
            text = "Stop"
            setAllCaps(false)
            textSize = 15f
            setTextColor(getColor(R.color.text_primary))
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.surface))
            setOnClickListener { onStopClicked() }
        }
        buttons.addView(
            startButton,
            LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(10) }
        )
        buttons.addView(stopButton, LinearLayout.LayoutParams(0, dp(50), 1f))
        root.addView(buttons)

        val statsCard = card()
        root.addView(statsCard, cardParams())
        statsCard.addView(sectionTitle("Statistics"))
        outputValue = addRow(statsCard, "Output")
        framesValue = addRow(statsCard, "Frames")
        rateValue = addRow(statsCard, "Measured USB rate")
        latencyValue = addRow(statsCard, "Capture to encode")
        queueValue = addRow(statsCard, "USB queue")

        root.addView(TextView(this).apply {
            text = "Android asks for screen capture permission each time you start. " +
                "The USB permission dialog appears once per accessory. " +
                "No pairing code, account or network is used. Cellular data stays active. " +
                "Rotate the phone while casting and the stream follows the new shape."
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(18), 0, 0)
        })

        return scroll
    }

    private fun restoreSelection() {
        val res = Settings.loadInt(this, "resolution", Settings.DEFAULT_RESOLUTION)
            .coerceIn(0, Settings.resolutionLabels.size - 1)
        val fps = Settings.loadInt(this, "fps", Settings.DEFAULT_FPS)
            .coerceIn(0, Settings.fpsLabels.size - 1)
        val bitrate = Settings.loadInt(this, "bitrate", Settings.DEFAULT_BITRATE)
            .coerceIn(0, Settings.bitrateLabels.size - 1)
        resolutionSpinner.setSelection(res)
        fpsSpinner.setSelection(fps)
        bitrateSpinner.setSelection(bitrate)

        val listener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                if (restoring) return
                Settings.saveInt(this@MainActivity, "resolution", resolutionSpinner.selectedItemPosition)
                Settings.saveInt(this@MainActivity, "fps", fpsSpinner.selectedItemPosition)
                Settings.saveInt(this@MainActivity, "bitrate", bitrateSpinner.selectedItemPosition)
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        resolutionSpinner.onItemSelectedListener = listener
        fpsSpinner.onItemSelectedListener = listener
        bitrateSpinner.onItemSelectedListener = listener
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(getColor(R.color.surface))
        }
    }

    private fun cardParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        setTextColor(getColor(R.color.text_primary))
        textSize = 15f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, 0, 0, dp(6))
    }

    private fun addRow(parent: LinearLayout, label: String): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5), 0, dp(5))
        }
        val name = TextView(this).apply {
            text = label
            setTextColor(getColor(R.color.text_secondary))
            textSize = 13f
        }
        val value = TextView(this).apply {
            setTextColor(getColor(R.color.text_primary))
            textSize = 13f
            gravity = Gravity.END
            setPadding(dp(12), 0, 0, 0)
        }
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            value,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        parent.addView(row)
        return value
    }

    private fun addSpinner(parent: LinearLayout, label: String, items: Array<String>): Spinner {
        parent.addView(TextView(this).apply {
            text = label
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(12), 0, 0)
        })
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                items
            ).also { adapter ->
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        parent.addView(
            spinner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return spinner
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
