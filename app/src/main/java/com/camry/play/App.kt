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
        Car.night = Prefs.on(Prefs.NIGHT)   // 车机那头还没答复之前，先当作和上次一样
        Car.start(this)
        Chip.start(this)
        Meter.start(this)
        FlowPage.start(this)
        Cast.start(this)
        Hotspot.start(this)
        Bluetooth.start(this)
        SimPage.start()
        WifiMode.start()
    }
}
