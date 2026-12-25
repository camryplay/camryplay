package com.camry.play

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/** 仪表媒体页：默认完全不动；打开后投屏开始改、结束改回去；没改回去的下次启动补上。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], application = Application::class)
class MeterTest {
    private val app = RuntimeEnvironment.getApplication()
    private val root = Meter.root
    private val ran = ArrayList<String>()
    private var answer = "ok 改好了"
    private val noted get() = Undo.of(app).noted(Undo.METER)

    private val guarded get() = Undo.of(app).noted(Undo.NAVI)

    @Before
    fun setUp() {
        Prefs.init(app)
        for (p in arrayOf(Prefs.METER_NAME, Prefs.METER_ICON, Prefs.METER_TRACK, Prefs.PHONE_NAVI)) Prefs[p] = p.def
        Undo.of(app).done(Undo.METER)
        Undo.of(app).done(Undo.NAVI)
        Meter.root = {
            ran.add(it.substringAfter("libmeter.so ").substringBefore(" >"))
            // 改之前那一笔一定已经记下了
            assertTrue((if ("libmeter.so navi" in it) guarded else noted) >= 0)
            if (answer.isNotEmpty()) File(app.filesDir, "run/meter.txt").writeText(answer + "\n")
            null
        }
        go { Meter.start(app) }
    }

    @After
    fun tearDown() {
        cast(false)
        Meter.root = root
    }

    private fun go(what: () -> Unit) {
        what()
        for (t in Thread.getAllStackTraces().keys) if (t.name == "meter") t.join(TimeUnit.SECONDS.toMillis(5))
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun cast(on: Boolean): Boolean {
        var done = false
        go { Meter.cast(on) { done = true } }
        return done
    }

    private fun test(on: Boolean): String? {
        var why: String? = "没有回"
        go { Meter.test(on) { why = it } }
        return why
    }

    @Test
    fun touchesNothingByDefault() {
        // 曲目那一头照样等得到「好了」，该发的发、该清的清
        assertTrue(cast(true))
        assertNull(test(true))
        assertNull(test(false))
        assertTrue(cast(false))
        assertTrue(ran.isEmpty())
        assertEquals(-1, noted)
    }

    @Test
    fun changesWhileCastingAndPutsBack() {
        Prefs[Prefs.METER_NAME] = 1
        cast(true)
        assertEquals(listOf("apply 12 1"), ran)
        assertEquals('+', Meter.state[0])
        go { Prefs[Prefs.METER_ICON] = 5 }
        assertEquals("选了别的图标马上换", "apply 5 1", ran.last())
        cast(false)
        assertEquals("revert", ran.last())
        assertEquals(-1, noted)
        cast(false)
        assertEquals(3, ran.size)
    }

    @Test
    fun switchingOffWhileCastingPutsBack() {
        Prefs[Prefs.METER_NAME] = 1
        cast(true)
        go { Prefs[Prefs.METER_NAME] = 0 }
        assertEquals(listOf("apply 12 1", "revert"), ran)
        assertEquals(-1, noted)
    }

    @Test
    fun leavingTheDebugPageKeepsItWhileCasting() {
        Prefs[Prefs.METER_NAME] = 1
        cast(true)
        test(true)
        test(false)
        assertTrue("revert" !in ran)
        cast(false)
        assertEquals("revert", ran.last())
    }

    @Test
    fun aTrialIconIsNeverKept() {
        Prefs[Prefs.METER_NAME] = 1
        cast(true)
        Meter.trial = 3
        test(true)
        assertEquals("apply 3 1", ran.last())
        test(false)
        assertEquals("离开就换回设置里的", "apply 12 1", ran.last())
        assertEquals(12, Prefs[Prefs.METER_ICON])
    }

    @Test
    fun finishesTheJobAfterACrash() {
        Undo.of(app).note(Undo.METER, 1)
        go { Meter.start(app) }
        assertEquals(listOf("revert"), ran)
        assertEquals(-1, noted)
    }

    @Test
    fun remembersUntilItIsReallyPutBack() {
        Prefs[Prefs.METER_NAME] = 1
        cast(true)
        answer = "no 名字写不进去"
        cast(false)
        assertEquals(1, noted)
        answer = ""                           // 程序没跑起来也算没还原
        cast(false)
        assertEquals(1, noted)
        answer = "ok 改回原样了"
        cast(false)
        assertEquals(-1, noted)
    }

    @Test
    fun holdsBackTheStockMapsOnlyWhileCasting() {
        Prefs[Prefs.PHONE_NAVI] = 1
        go { Meter.start(app) }
        assertTrue("没投屏不动", ran.isEmpty())
        cast(true)
        cast(false)
        cast(false)
        assertEquals("不碰媒体页", listOf("navi on", "navi off"), ran)
        assertEquals(-1, guarded)
    }

    @Test
    fun theMapSwitchWorksMidCast() {
        cast(true)
        go { Prefs[Prefs.PHONE_NAVI] = 1 }
        go { Prefs[Prefs.PHONE_NAVI] = 0 }
        assertEquals(listOf("navi on", "navi off"), ran)
    }

    @Test
    fun letsTheStockMapsGoAfterACrash() {
        Undo.of(app).note(Undo.NAVI, 1)
        answer = "no 写不进去"
        go { Meter.start(app) }
        assertEquals("没放开就还记着", 1, guarded)
        answer = "ok 改回原样了"
        go { Meter.start(app) }
        assertEquals(listOf("navi off", "navi off"), ran)
        assertEquals(-1, guarded)
    }

    @Test
    fun unknownMapServiceIsLeftAlone() {
        Prefs[Prefs.PHONE_NAVI] = 1
        answer = "none 不认识这一版车机地图服务"
        cast(true)
        cast(false)
        assertEquals(listOf("navi on"), ran)
        assertEquals(-1, guarded)
    }

    @Test
    fun unknownFirmwareIsLeftAlone() {
        Prefs[Prefs.METER_NAME] = 1
        answer = "none 不认识这一版仪表服务"
        assertEquals("不认识这一版仪表服务", test(true))
        assertEquals(-1, noted)
        test(false)
        assertEquals(1, ran.size)
    }
}
