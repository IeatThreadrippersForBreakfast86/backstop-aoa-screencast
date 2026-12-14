package com.pixelcast.android

import android.app.Application

class PixelCastApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The USB link lives for the whole process lifetime so that the status
        // shown by the UI is always the real state of the accessory.
        Link.init(this)
    }
}
