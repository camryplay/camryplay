package com.camry.play

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 不连车机，把每一屏按 1280×720、160 dpi 画成图片，放在 build/screens 下面给人看。
 * 同时检查连接状态机和界面能走通。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    private fun shot(name: String, vararg extras: Pair<String, Any>) {
        val i = Intent(Intent.ACTION_MAIN)
        for ((k, v) in extras) if (v is Int) i.putExtra(k, v) else i.putExtra(k, v as String)
        val controller = Robolectric.buildActivity(MainActivity::class.java, i).setup()
        val a = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val v = a.window.decorView
        assertEquals(1280, v.width)
        assertEquals(720, v.height)
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File("build/screens")
        dir.mkdirs()
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    @Test
    fun drawEveryScreen() {
        for (night in 0..1) {
            val t = if (night == 0) "day" else "night"
            shot("connect-idle-$t", "demo" to "idle", "night" to night)
            shot("connect-run-$t", "demo" to "run", "night" to night)
            shot("connect-fail-$t", "demo" to "fail", "night" to night)
            shot("connect-ok-$t", "demo" to "ok", "night" to night)
            shot("phones-$t", "demo" to "ok", "night" to night, "sheet" to "phones")
            shot("pair-$t", "demo" to "idle", "night" to night, "sheet" to "pair", "code" to "428 615")
            for (p in 1..5) shot("settings$p-$t", "demo" to "ok", "night" to night, "page" to p, "key" to 1)
            for (tab in 0..2) shot("debug$tab-$t", "demo" to "ok", "night" to night, "tab" to tab, "page" to 6, "key" to 1)
            Prefs[Prefs.DEBUG] = 1
            shot("logs-$t", "demo" to "ok", "night" to night, "page" to 7, "logs" to "1")
            shot("export-$t", "demo" to "ok", "night" to night, "page" to 7, "sheet" to "export")
            Prefs[Prefs.DEBUG] = 0
            shot("logs-off-$t", "demo" to "ok", "night" to night, "page" to 7)
            shot("quick-$t", "demo" to "ok", "night" to night, "sheet" to "quick")
        }
    }

    @Test
    fun sessionRemembersThePreviousRun() {
        Prefs.init(org.robolectric.RuntimeEnvironment.getApplication())
        Session.end()
        Session.prev.fill(0)
        Session.begin("iPhone", 1000)
        assertEquals(Session.CONNECTING, Session.state)
        Session.stageDone(1600)
        Session.stageDone(1800)
        assertEquals(2, Session.stage)
        Session.stageDone(3400)
        Session.stageDone(4300)
        assertEquals(Session.CONNECTED, Session.state)
        assertEquals(3300, Session.total(Session.ms))
        assertEquals(0, Session.total(Session.prev))
        // 断开后，这一次就成了「上次」，并且存了下来
        Session.end()
        assertEquals(Session.IDLE, Session.state)
        assertTrue(Session.prev.contentEquals(intArrayOf(600, 200, 1600, 900)))
        val saved = IntArray(4)
        Prefs.loadTimes(saved)
        assertTrue(saved.contentEquals(intArrayOf(600, 200, 1600, 900)))
        // 失败的连接不算「上次」
        Session.begin("iPhone", 0)
        Session.stageDone(500)
        Session.fail("超时", "", 15500)
        assertEquals(Session.FAILED, Session.state)
        assertEquals(15000, Session.waited)
        Session.end()
        assertTrue(Session.prev.contentEquals(intArrayOf(600, 200, 1600, 900)))
    }
}
