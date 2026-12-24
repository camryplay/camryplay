package com.camry.play

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 自己打开我们的界面：车机上电后（设置里的「开机自启」），用户切到爱趣听时（「自动打开」，见 [flow]）。
 *
 * 上电：只靠收系统的通知，不往系统里放任何东西。
 *
 * 车机平时上电是恢复内存快照，不是重新开机。实测（2026-12-23）上电 1 秒后系统会专门给我们这个包名发一条
 * 「开机完成」；先锋上电时发的 [RESUME] 留作后备，它要排队，晚得多。
 * 开关关着时这个接收器是停用的，系统不会为它起我们的进程。
 */
class Boot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RESUME && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // 同一次上电的另一条通知：已经打开过了，用户可能已经自己切走，不再抢回来
        if (since() in 0 until SAME_MS) return
        openedAt = System.currentTimeMillis()
        home = false
        realName = false
        open(context, "车机上电，自动打开（${intent.action?.substringAfterLast('.')}）")
    }

    companion object {
        const val RESUME = "jp.pioneer.ceam.EXTEND_ACTION_RESUME"

        /** 两条通知隔这么久以内算同一次上电。 */
        private const val SAME_MS = 60_000L

        /** 原厂桌面自己启动：在我们打开后 1.5 秒左右盖上来。过了这段时间桌面再出来，就是用户按的。 */
        private const val HOME_MS = 10_000L
        private const val HOME = "ceam.home/.screens.screen.MM_07_02_01 "

        /** 原厂桌面弹的「请用微信扫描二维码完成实名认证」：上电约 33 秒时弹。页面是单独的，不会和用户回桌面弄混。 */
        private const val REAL_NAME_MS = 180_000L
        private const val REAL_NAME = "ceam.home/.screens.screen.MM_07_02_09 "

        /** 上电后打开界面的时刻。用钟表时间：恢复快照后开机计时会回到过去，钟表不会。 */
        @Volatile
        private var openedAt = 0L

        // 这两种盖住的，每次上电各只回来一次
        @Volatile
        private var home = false

        @Volatile
        private var realName = false

        /** 现在最上面是不是这个页面。应用自己查不到别人的页面，要 root。测试里换成假的。 */
        internal var showing: (String) -> Boolean = { Root.run("dumpsys activity activities | grep mResumedActivity | grep -qF '$it'") == null }

        private fun since() = if (openedAt == 0L) -1 else System.currentTimeMillis() - openedAt

        /** 界面被盖住了。刚上电时看一眼是谁盖的；平时什么都不做。在主线程调。 */
        fun left(context: Context) {
            val t = since()
            if (t !in 0 until REAL_NAME_MS || realName) return
            val app = context.applicationContext
            Thread({ look(app, t < HOME_MS, 600) }, "boot").start()
        }

        /** 只有原厂桌面自己启动、弹实名认证这两种才回来。页面切换要一点时间，看三次。 */
        internal fun look(app: Context, early: Boolean, wait: Long) {
            for (i in 0 until 3) {
                Thread.sleep(wait)
                if (Video.front) return
                if (early && !home && showing(HOME)) {
                    home = true
                    return open(app, "原厂桌面启动时盖住了我们，回到前台")
                }
                if (!realName && showing(REAL_NAME)) {
                    realName = true
                    return open(app, "实名认证页盖住了我们，回到前台")
                }
            }
        }

        /** 切到爱趣听后可能盖住我们的：爱趣听自己；原厂桌面（819B 和 813B 的页名开头一样），2026-12-24 实车见过，谁调出来的还不知道。 */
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
