package com.camry.play

import android.app.Application
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Prefs.loadTimes(Session.prev)
        Logs.verbose = Prefs.on(Prefs.DEBUG)
        Logs.start(File(filesDir, "logs"))
        Logs.core("CamryPlay ${BuildConfig.VERSION_NAME} 启动")
        Car.start(this)
        Chip.start(this)
        Cast.start(this)
        Hotspot.start(this)
    }
}
