package com.jarvis.assistant

import android.app.Application
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.JarvisController

class JarvisApplication : Application() {

    val preferences: JarvisPreferences by lazy {
        JarvisPreferences(this)
    }

    val controller: JarvisController by lazy {
        JarvisController(this, preferences)
    }

    override fun onTerminate() {
        controller.shutdown()
        super.onTerminate()
    }
}
