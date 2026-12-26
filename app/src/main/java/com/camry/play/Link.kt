package com.camry.play

/** 配对过的手机。 */
/** 一台配对过的手机。[near] 是它现在蓝牙连着车机。 */
class Phone(val name: String, val address: String, val lastUsed: Long, val near: Boolean = false)

/**
 * 连接的发起、取消和断开。只在主线程调用。
 */
object Link {
    /** 配对过的手机，最近用的在前。 */
    val phones = ArrayList<Phone>()

    /** 投屏时报给手机的车名。不是蓝牙名，蓝牙名是原厂的。 */
    const val CAR_NAME = "Toyota Camry"

    fun connect(p: Phone) {
        Logs.core("连接 ${p.name}")
        Bluetooth.connect(p.address)
    }

    fun retry() {
        Logs.core("重试连接")
        Bluetooth.connect("")
    }

    fun cancel() {
        Logs.core("取消连接")
        Bluetooth.release()
        Cast.disconnect()
        Session.end()
    }

    fun disconnect() {
        Logs.core("手动断开连接")
        Bluetooth.release()
        Cast.disconnect()
        Session.end()
    }

    fun forget(p: Phone) {
        phones.remove(p)
        Logs.core("移除手机 ${p.name}")
    }
}
