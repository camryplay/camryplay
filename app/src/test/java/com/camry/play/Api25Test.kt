package com.camry.play

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 在车机的系统版本（Android 7.1，API 25）的框架代码上把每一屏搭一遍、点一遍。
 * 用了 API 25 没有的接口，这里会直接报错。这个版本画不出图，只走代码。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], qualifiers = "w1280dp-h720dp-land-mdpi")
class Api25Test {
    private fun open(vararg extras: Pair<String, Any>) {
        val i = Intent(Intent.ACTION_MAIN)
        for ((k, v) in extras) if (v is Int) i.putExtra(k, v) else i.putExtra(k, v as String)
        val controller = Robolectric.buildActivity(MainActivity::class.java, i).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val v = controller.get().window.decorView
        v.draw(Canvas(Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)))
        controller.pause().stop().destroy()
    }

    @Test
    fun everyScreenBuildsOnApi25() {
        for (state in arrayOf("idle", "run", "fail", "ok")) open("demo" to state, "night" to 1)
        for (sheet in arrayOf("phones", "pair", "export", "quick")) open("demo" to "ok", "sheet" to sheet, "code" to "428 615")
        for (page in 1..7) open("demo" to "ok", "page" to page, "logs" to "1", "key" to 1)
        for (tab in 0..2) open("demo" to "ok", "page" to 6, "tab" to tab)
    }

    @Test
    fun disconnectNeedsTwoTaps() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("demo", "ok")).setup()
        val a = controller.get()
        fun find(text: String): android.view.View? {
            val out = ArrayList<android.view.View>()
            a.window.decorView.findViewsWithText(out, text, android.view.View.FIND_VIEWS_WITH_TEXT)
            return (out.firstOrNull()?.parent as android.view.View?)
        }
        find("断开连接")!!.performClick()
        assertEquals(Session.CONNECTED, Session.state)   // 点一次只是变成「确认断开」
        find("确认断开")!!.performClick()
        assertEquals(Session.IDLE, Session.state)
        controller.pause().stop().destroy()
    }
}
