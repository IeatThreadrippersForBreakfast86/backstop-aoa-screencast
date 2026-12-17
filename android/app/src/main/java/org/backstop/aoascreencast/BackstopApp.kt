package org.backstop.aoascreencast

import android.app.Application

class BackstopApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The USB link lives for the whole process lifetime so that the status
        // shown by the UI is always the real state of the accessory.
        Link.init(this)
    }
}
