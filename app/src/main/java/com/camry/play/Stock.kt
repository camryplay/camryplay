package com.camry.play

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper

/**
 * 车机自带的两个应用，用户可以选择禁用，给投屏让出处理器和内存。默认不动它们。
 *
 * 这是唯一一处改别的应用的地方，用户要求的。禁用由系统记着，断电以后还在，不然上电时它们照样启动；
 * 我们被卸载时也还在，所以要先取消禁用再卸载。忘了的话重新装上，开关会照系统里的实际情况显示，再关掉就行。
 * 恢复用 default-state：回到出厂时的「没人动过」，不是「被人启用」。
 */
internal enum class Stock(val pref: Pref, private val label: String, private val pkg: String) {
    SPEECH(Prefs.NO_SPEECH, "腾讯语音", "com.tencent.wecarspeech"),
    FLOW(Prefs.NO_FLOW, "爱趣听", "com.tencent.wecarflow");

    /** 让设置跟系统里的实际情况一致。 */
    fun read(context: Context) {
        Prefs[pref] = if (disabled(context)) 1 else 0
    }

    /** 开关动了。[failed] 在主线程上告诉界面：没弄成，开关已经拨回去了，要重画。 */
    fun sync(context: Context, failed: () -> Unit) {
        val app = context.applicationContext
        Thread({ if (!apply(app)) Handler(Looper.getMainLooper()).post { read(app); failed() } }, "stock").start()
    }

    /** 命令要一两秒，连着拨几下也一条一条来，每次都看开关最后停在哪。没弄成回 false。 */
    @Synchronized
    internal fun apply(context: Context): Boolean {
        val want = Prefs.on(pref)
        if (disabled(context) == want) return true
        val why = root(if (want) "pm disable-user --user 0 $pkg" else "pm default-state --user 0 $pkg")
        val ok = disabled(context) == want
        val what = if (want) "禁用" else "恢复"
        if (ok) Logs.core("${label}已$what") else Logs.warn("${label}没能$what：${why ?: "系统没有改过来"}")
        return ok
    }

    private fun disabled(context: Context) = try {
        !context.packageManager.getApplicationInfo(pkg, 0).enabled
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    companion object {
        /** 测试里换成假的。 */
        internal var root: (String) -> String? = Root::run
    }
}
