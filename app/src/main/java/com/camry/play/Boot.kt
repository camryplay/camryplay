package com.camry.play

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 自己打开我们的界面：车机上电后（设置里的「开机自启」），用户切到爱趣听时（「自动打开」，见 [flow]）。
 *
 * 上电：只靠收系统的通知，不往系统里放任何东西。
 *
 * 车机平时上电是恢复内存快照，不是重新开机。实测（2026-12-23）上电 1 秒后系统会专门给我们这个包名发一条
 * 「开机完成」；先锋上电时发的 [RESUME] 留作后备，它要排队，晚得多。
 * 开关关着时这个接收器是停用的，系统不会为它起我们的进程。
 *
 * 原厂桌面在上电 1 秒时也请求到前面来，要等警告画面摆好才轮到它，实测是我们收到通知后 1.1 秒多一点。
 * 所以先让它这一次叫不出来（[FlowPage.hold]），再打开我们的界面，几秒后还原；桌面本来就在我们下面，按桌面键照常回去。
 * 没挡成就等它出来以后再打开，不然会被它盖住。连接不等这个：热点和蓝牙在进程起来时就开始了，见 [App]。
 */
class Boot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RESUME && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // 同一次上电的另一条通知：已经打开过了，用户可能已经自己切走，不再抢回来
        if (since() in 0 until SAME_MS) return
        openedAt = System.currentTimeMillis()
        home = false
        val app = context.applicationContext
        if (Prefs.on(Prefs.BOOT_ADB)) autoAdb()
        val main = Handler(Looper.getMainLooper())
        var done = false        // 只在主线程上动
        fun go(how: String) {
            if (done) return
            done = true
            if (!Video.front) open(app, "车机上电，自动打开（${intent.action?.substringAfterLast('.')}，$how）")
        }
        FlowPage.hold { main.post { go("挡住了原厂桌面") } }
        main.postDelayed({ go("没挡住原厂桌面") }, AFTER_HOME_MS)
        main.postDelayed({ FlowPage.release() }, HOLD_MS)
    }

    companion object {
        const val RESUME = "jp.pioneer.ceam.EXTEND_ACTION_RESUME"

        /** 打 adb 的方式，测试里换成假的。 */
        internal var adb: () -> String? = { Root.adb() }

        /** 上电打开 adb 以后，隔这么久再打开一次。 */
        internal const val ADB_AGAIN_MS = 5_000L

        /**
         * 上电后自动把 USB 口切到 adb，不然重启后口子回到接 U 盘/手机，电脑就连不上了。
         * 刚上电时原厂 root 服务可能还没起来，隔一会儿再试几次；5 秒后再打开一次，
         * 免得刚上电时系统还在初始化 USB，第一次切过去没生效。
         */
        internal fun autoAdb(againMs: Long = ADB_AGAIN_MS) {
            Thread({
                var why: String? = null
                for (i in 0 until 5) {
                    why = adbOnce()
                    if (why == null) break
                    try {
                        Thread.sleep(300L shl i)
                    } catch (e: InterruptedException) {
                        return@Thread
                    }
                }
                if (why == null) Logs.core("上电：已把 USB 口切到 adb")
                else Logs.warn("上电：自动打开 adb 失败，$why")
                try {
                    Thread.sleep(againMs)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                val again = adbOnce()
                if (again == null) Logs.core("上电 5 秒后：再把 USB 口切到 adb")
                else Logs.warn("上电 5 秒后：再打开 adb 失败，$again")
            }, "auto-adb").apply { isDaemon = true }.start()
        }

        private fun adbOnce(): String? = try {
            adb()
        } catch (e: Throwable) {
            e.message ?: e.javaClass.simpleName
        }

        /** 两条通知隔这么久以内算同一次上电。 */
        private const val SAME_MS = 60_000L

        /** 没挡住原厂桌面的话，收到上电通知后等这么久再打开界面，让它先出来。 */
        internal const val AFTER_HOME_MS = 1_300L

        /** 挡这么久就还原，这期间按桌面键没有反应。大部分时间警告画面还在。 */
        internal const val HOLD_MS = 4_000L

        /** 桌面万一来得比我们晚，还是会盖上来。过了这段时间桌面再出来，就是用户按的。 */
        private const val HOME_MS = 10_000L
        private const val HOME = "ceam.home/.screens.screen.MM_07_02_01 "

        /** 收到上电通知的时刻。用钟表时间：恢复快照后开机计时会回到过去，钟表不会。 */
        @Volatile
        private var openedAt = 0L

        /** 每次上电只回来一次。 */
        @Volatile
        private var home = false

        /** 现在最上面是不是这个页面。应用自己查不到别人的页面，要 root。测试里换成假的。 */
        internal var showing: (String) -> Boolean = { Root.run("dumpsys activity activities | grep mResumedActivity | grep -qF '$it'") == null }

        private fun since() = if (openedAt == 0L) -1 else System.currentTimeMillis() - openedAt

        /** 界面被盖住了。刚上电时看一眼是谁盖的；平时什么都不做。在主线程调。 */
        fun left(context: Context) {
            if (since() !in 0 until HOME_MS || home) return
            val app = context.applicationContext
            Thread({ look(app, 600) }, "boot").start()
        }

        /** 只有原厂桌面自己启动才回来。马上看一次，页面切换要一点时间，一共看三次。上电后弹的 4G 激活页归 [SimPage] 管。 */
        internal fun look(app: Context, wait: Long) {
            for (i in 0 until 3) {
                if (i > 0) Thread.sleep(wait)
                if (Video.front || home) return
                if (showing(HOME)) {
                    home = true
                    return open(app, "原厂桌面启动时盖住了我们，回到前台")
                }
            }
        }

        /**
         * 切到爱趣听后可能盖住我们的。爱趣听自己：投屏时 [FlowPage] 已经不让它出来，没投屏时还会。
         * 原厂桌面（819B 和 813B 的页名开头一样）：音源掉到「关」时，前面要是原厂的收音机、蓝牙音乐页，它就把桌面叫出来。
         */
        private val COVERS = arrayOf("com.tencent.wecarflow/" to "爱趣听", "ceam.home/.screens.screen.MM_07_02_01" to "原厂桌面")
        private val MAPS = arrayOf("com.tencent.wecarnavi/", "com.autonavi.amapauto/")

        /** 正在处理一次「切到爱趣听」。仪表和音源的两个通知可能挨着来，只算一次。 */
        private val picked = AtomicBoolean()

        /** 用户切到了爱趣听：开关开着、我们不在前台，就打开。哪个线程都能调。 */
        fun flow(context: Context) {
            if (!Prefs.on(Prefs.AUTO_OPEN) || Video.front || !picked.compareAndSet(false, true)) return
            val app = context.applicationContext
            Thread({
                try {
                    follow(app, 600)
                } finally {
                    picked.set(false)
                }
            }, "flow").start()
        }

        /**
         * 车机自带地图在前台时不动，和原厂一样。随后不到两秒里被 [COVERS] 盖住就回来，每种只回来一次。
         * 用户正好在这时候自己按桌面，也会被拉回来一次。
         */
        internal fun follow(app: Context, wait: Long) {
            if (MAPS.any { showing(it) }) return
            open(app, "切到了爱趣听，自动打开")
            val left = COVERS.toMutableList()
            for (i in 0 until 3) {
                Thread.sleep(wait)
                if (Video.front) continue
                val by = left.find { showing(it.first) } ?: continue
                left.remove(by)
                open(app, "${by.second}盖住了我们，回到前台")
            }
        }

        private fun open(context: Context, why: String) {
            Logs.core(why)
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        /** 让接收器跟着「开机自启」开关走。系统记着这个状态，卸载时一起清掉。 */
        fun sync(context: Context) {
            val pm = context.packageManager
            val me = ComponentName(context, Boot::class.java)
            val want = if (Prefs.on(Prefs.AUTO_START)) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (pm.getComponentEnabledSetting(me) != want) pm.setComponentEnabledSetting(me, want, PackageManager.DONT_KILL_APP)
        }
    }
}
