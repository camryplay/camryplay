package com.camry.play

import android.content.Intent
import android.os.SystemClock
import com.camry.play.ui.exportSheet
import com.camry.play.ui.pairSheet
import com.camry.play.ui.phonesSheet
import com.camry.play.ui.quickSheet

/**
 * 只在调试版里用：没有车机和手机时，用启动参数摆出各种状态看界面。正式版里这段代码会被裁掉。
 * 例：am start -n <包名>/com.camry.play.MainActivity --es demo ok --ei page 7 --es sheet export
 */
object Demo {
    private const val PHONE = "iPhone 15 Pro"

    fun handle(a: MainActivity, i: Intent) {
        val now = SystemClock.uptimeMillis()
        if (i.hasExtra("night")) Car.night = i.getIntExtra("night", 0) != 0
        when (i.getStringExtra("demo")) {
            "idle" -> {
                Session.end()
                intArrayOf(580, 180, 1740, 910).copyInto(Session.prev)
            }
            "run" -> {
                Session.end()
                intArrayOf(610, 180, 1570, 910).copyInto(Session.prev)
                Session.begin(PHONE, now - 1420)
                Session.stageDone(now - 780)
                Session.stageDone(now - 600)
            }
            "fail" -> {
                Session.end()
                intArrayOf(610, 180, 1570, 910).copyInto(Session.prev)
                Session.begin(PHONE, now - 15820)
                Session.stageDone(now - 15180)
                Session.stageDone(now - 15000)
                Session.fail("手机没有加入车机热点", "检查手机 Wi-Fi 是否打开，然后重试", now)
            }
            "ok" -> {
                Session.end()
                intArrayOf(580, 180, 1740, 910).copyInto(Session.prev)
                Session.begin(PHONE, now)
                Session.stageDone(now + 610)
                Session.stageDone(now + 790)
                Session.stageDone(now + 2360)
                Session.stageDone(now + 3270)
                if (Link.phones.isEmpty()) {
                    Link.phones.add(Phone(PHONE, "00:00:00:00:00:01", System.currentTimeMillis()))
                    Link.phones.add(Phone("iPhone 13", "00:00:00:00:00:02", System.currentTimeMillis() - 3 * 86400000L))
                }
            }
        }
        if (i.hasExtra("logs")) {
            Logs.core("发现 iPhone 15 Pro，开始蓝牙握手")
            Logs.core("蓝牙 iAP2 链路建立 · 0.61 秒")
            Logs.core("鉴权通过 · 0.18 秒")
            Logs.core("手机加入热点 192.168.50.2 · 1.57 秒")
            Logs.core("首帧画面 1280×720 60 帧 · 0.91 秒")
            Logs.ok("连接完成，从发现手机到出画面 3.27 秒")
            Logs.core("HUD 显示：左转 350 米 中山北路（车速 62，提前 300 米）")
            Logs.core("方向盘按了下一首，已发给手机")
            Logs.warn("取不到车速，HUD 改按默认 60 km/h 计算")
            for (k in 0 until 40) Logs.v { "iAP2 收到 0x4E0$k，长度 ${k * 7}" }
        }
        if (i.hasExtra("key")) {
            Car.key = i.getIntExtra("key", 1)
            Car.keyAt = System.currentTimeMillis()
            Car.title = "海边的周末"
            Car.artist = "木吉他合集"
            Car.album = "夏日公路"
            Car.speed = 62
        }
        if (i.hasExtra("code")) Link.pairCode = i.getStringExtra("code") ?: ""
        if (i.hasExtra("tab")) a.debugTab = i.getIntExtra("tab", 0)
        if (i.hasExtra("page")) a.show(i.getIntExtra("page", 0))
        when (i.getStringExtra("sheet")) {
            "phones" -> a.openOverlay(::phonesSheet)
            "pair" -> a.openOverlay(::pairSheet)
            "export" -> a.openOverlay(::exportSheet)
            "quick" -> {
                a.showProjection()
                a.openOverlay(::quickSheet)
            }
            "none" -> a.closeOverlay()
        }
    }
}
