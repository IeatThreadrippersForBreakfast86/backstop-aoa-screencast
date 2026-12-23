package org.backstop.aoascreencast

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display

/**
 * Stream presets, persisted in SharedPreferences.
 *
 * The preset is the longest edge of the coded frame, so the same setting gives a portrait
 * frame (862×1920) or a landscape one (1920×862) when the phone turns. The aspect ratio of
 * the current display is always preserved and both dimensions are forced to even numbers
 * because H.264 requires it.
 *
 * The order of the three lists matches the option order in the phone UI
 * (assets/ui.html).
 */
object Settings {
    const val PREFS = "backstop"

    val resolutionLabels = arrayOf(
        "1920 long edge",
        "1280 long edge",
        "2560 long edge",
        "Native device"
    )
    val resolutionLongEdges = intArrayOf(1920, 1280, 2560, 0)

    val fpsLabels = arrayOf("30 fps", "60 fps", "90 fps", "120 fps")
    val fpsValues = intArrayOf(30, 60, 90, 120)

    val bitrateLabels = arrayOf(
        "10 Mbit/s",
        "15 Mbit/s",
        "25 Mbit/s",
        "35 Mbit/s",
        "50 Mbit/s"
    )
    val bitrateValues = intArrayOf(10_000_000, 15_000_000, 25_000_000, 35_000_000, 50_000_000)

    const val DEFAULT_RESOLUTION = 0
    const val DEFAULT_FPS = 1
    const val DEFAULT_BITRATE = 2

    fun loadInt(context: Context, key: String, fallback: Int): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(key, fallback)

    fun saveInt(context: Context, key: String, value: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(key, value).apply()
    }

    /**
     * Coded frame size for the given long edge (0 = native display size).
     * The result follows the orientation of the display size that is passed in.
     */
    fun codedSize(displayWidth: Int, displayHeight: Int, longEdge: Int): Pair<Int, Int> {
        var w = if (displayWidth > 0) displayWidth else 1080
        var h = if (displayHeight > 0) displayHeight else 1920
        if (longEdge > 0) {
            val longest = maxOf(w, h)
            if (longest > longEdge) {
                val scale = longEdge.toDouble() / longest.toDouble()
                w = (w * scale).toInt()
                h = (h * scale).toInt()
            }
        }
        w = (w / 2) * 2
        h = (h / 2) * 2
        return w.coerceAtLeast(2) to h.coerceAtLeast(2)
    }

    /** Real display size of the profile the app runs in. */
    fun displaySize(context: Context): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        var w = dm.widthPixels
        var h = dm.heightPixels
        try {
            val displayManager =
                context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                val metrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    w = metrics.widthPixels
                    h = metrics.heightPixels
                }
            }
        } catch (_: Throwable) {
            // Fall back to the resource metrics above.
        }
        if (w <= 0 || h <= 0) {
            w = 1080
            h = 1920
        }
        return w to h
    }

}
