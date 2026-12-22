package com.camry.play

/** 配对过的手机。 */
/** 一台配对过的手机。[near] 是它现在蓝牙连着车机。 */
class Phone(val name: String, val address: String, val lastUsed: Long, val near: Boolean = false)

/**
 * 连接的发起、取消和断开，以及配对。只在主线程调用。
 * 蓝牙和投屏协议还没有接上：现在这里只记日志、改状态。
 */
object Link {
    /** 配对过的手机，最近用的在前。 */
    val phones = ArrayList<Phone>()

    /** 手机发起配对时车机这边的配对码；没有在配对时是空的。 */
    var pairCode = ""

    /** 投屏时报给手机的车名。不是蓝牙名，蓝牙名是原厂的（[Bluetooth.name]）。 */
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

    fun confirmPair() {
        Logs.warn("蓝牙还没有接上，不能确认配对")
    }
}
