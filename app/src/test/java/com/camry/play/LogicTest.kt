package com.camry.play

import com.camry.play.ui.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test
    fun secondsRoundsToTwoPlaces() {
        assertEquals("0.61", seconds(612))
        assertEquals("0.05", seconds(48))
        assertEquals("3.27", seconds(3270))
        assertEquals("12.00", seconds(11996))
        assertEquals("0.00", seconds(0))
    }

    @Test
    fun ringKeepsNewestAndSkipsOverwritten() {
        val r = LogRing(4)
        val c = LogRing.Cursor(8)
        r.read(c)
        assertEquals(0, c.count)
        for (i in 0 until 6) r.add(i.toLong(), 0, "line$i")
        assertEquals(6, r.seq)
        assertEquals(4, r.size)
        c.from = 0
        r.read(c)
        assertEquals(4, c.count)
        assertEquals("line2", c.text[0])
        assertEquals("line5", c.text[3])
        assertEquals(5L, c.time[3])
        // 游标停在末尾，再读没有新行；再写一行只读到这一行。
        r.read(c)
        assertEquals(0, c.count)
        r.add(6, 2, "line6")
        r.read(c)
        assertEquals(1, c.count)
        assertEquals("line6", c.text[0])
        assertEquals(2, c.tone[0].toInt())
    }

    @Test
    fun ringReadsInBatchesAndSurvivesClear() {
        val r = LogRing(8)
        for (i in 0 until 7) r.add(i.toLong(), 0, "l$i")
        val c = LogRing.Cursor(3)
        val seen = ArrayList<String>()
        while (true) {
            r.read(c)
            if (c.count == 0) break
            for (i in 0 until c.count) seen.add(c.text[i]!!)
        }
        assertEquals(listOf("l0", "l1", "l2", "l3", "l4", "l5", "l6"), seen)
        r.clear()
        r.add(9, 0, "after")
        r.read(c)
        assertEquals(1, c.count)
        assertEquals("after", c.text[0])
        // 只看最后两行
        r.add(10, 0, "b")
        r.add(11, 0, "c")
        c.from = r.seq - 2
        r.read(c)
        assertEquals(2, c.count)
        assertEquals("b", c.text[0])
    }

    @Test
    fun hudBandsHaveSlackAtTheEdges() {
        val g = HudGate()
        assertEquals(1, g.band(60))
        assertEquals(1, g.band(82))   // 没到 85，不升档
        assertEquals(2, g.band(85))
        assertEquals(2, g.band(77))   // 没掉到 75 以下，不降档
        assertEquals(1, g.band(74))
        assertEquals(0, g.band(10))   // 一次可以降两档
        assertEquals(3, g.band(130))
        assertEquals(0, HudGate().band(39))
        assertEquals(3, HudGate().band(120))
    }

    @Test
    fun hudShowsOnceCloseEnoughAndStaysShown() {
        val lead = intArrayOf(150, 300, 600, 1000)
        val g = HudGate()
        assertFalse(g.show(350, 60, lead))
        assertTrue(g.show(300, 60, lead))
        // 车速降到最低档、距离还在 150 米以外，也不收回
        assertTrue(g.show(280, 20, lead))
        g.next()
        assertFalse(g.show(280, 20, lead))
        assertTrue(g.show(150, 20, lead))
    }

    /** 提前距离看现在的车速和最近 30 秒平均里大的那个，15 以下不算进平均。 */
    @Test
    fun hudLooksAtTheRecentAverageSpeed() {
        val lead = intArrayOf(150, 300, 600, 1000)
        val g = HudGate()
        var now = 1000L
        fun drive(speed: Int, seconds: Int) { for (i in 0 until seconds) { now += 1000; g.pace(speed, now) } }
        fun sees(distance: Int, speed: Int): Boolean { g.next(); return g.show(distance, speed, lead) }
        drive(60, 60)
        // 转弯慢了几秒，还按 40–80 那档
        drive(25, 8)
        assertTrue(sees(300, 25))
        // 停着、挪车多久都不算
        drive(0, 300)
        drive(14, 60)
        assertTrue(sees(300, 0))
        // 一直开得慢，才按最低档
        drive(25, 60)
        assertFalse(sees(300, 25))
        assertTrue(sees(150, 25))
        // 提速马上算，不等平均值
        assertTrue(sees(600, 90))
        // 一直没开到过 15：按最低档
        val slow = HudGate()
        slow.pace(5, 1000)
        assertFalse(slow.show(300, 5, lead))
        assertTrue(slow.show(150, 5, lead))
    }

    /** 几种路上各开一段，看这时提前多远：红绿灯、走走停停的堵车、上高速、下匝道。 */
    @Test
    fun hudLeadOnDifferentRoads() {
        val lead = intArrayOf(150, 300, 600, 1000)
        val g = HudGate()
        var now = 1000L
        fun reach(speed: Int): Int = lead.last { g.next(); it == lead[0] || g.show(it, speed, lead) }
        fun drive(speed: Int, seconds: Int): Int {
            var r = 0
            for (i in 0 until seconds) { now += 1000; g.pace(speed, now); r = reach(speed) }
            return r
        }
        // 市区：开 50，等红灯，起步，来回五次，一直是 300 米
        drive(50, 60)
        for (i in 0 until 5) {
            assertEquals(300, drive(0, 90))
            assertEquals(300, drive(20, 4))
            assertEquals(300, drive(50, 25))
        }
        // 堵车走走停停：慢慢变成 150 米
        for (i in 0 until 40) { drive(0, 15); drive(18, 5) }
        assertEquals(150, drive(18, 1))
        // 上高速：到 90 马上 600 米，到 130 马上 1000 米
        assertEquals(600, drive(90, 1))
        assertEquals(1000, drive(130, 1))
        // 下匝道：先还按高速看，慢下来一阵才变回 300 米
        drive(110, 120)
        assertEquals(600, drive(40, 5))
        assertEquals(300, drive(40, 40))
    }

    @Test
    fun threeFingersSwipeDown() {
        val t = ThreeFinger(80f)
        assertFalse(t.onTouch(0, 1, 100f))
        assertFalse(t.onTouch(ThreeFinger.POINTER_DOWN, 2, 100f))
        assertFalse(t.onTouch(ThreeFinger.MOVE, 2, 300f))       // 两指不算
        assertFalse(t.onTouch(ThreeFinger.POINTER_DOWN, 3, 100f))
        assertTrue(t.holding)
        assertFalse(t.onTouch(ThreeFinger.MOVE, 3, 150f))
        assertTrue(t.onTouch(ThreeFinger.MOVE, 3, 181f))
        assertFalse(t.onTouch(ThreeFinger.MOVE, 3, 300f))       // 只触发一次
        // 第四根手指按下就作废
        t.onTouch(ThreeFinger.POINTER_DOWN, 3, 100f)
        t.onTouch(ThreeFinger.POINTER_DOWN, 4, 100f)
        assertFalse(t.onTouch(ThreeFinger.MOVE, 4, 400f))
        // 往上滑不算
        t.onTouch(ThreeFinger.POINTER_DOWN, 3, 400f)
        assertFalse(t.onTouch(ThreeFinger.MOVE, 3, 100f))
        // 抬起一根手指就作废
        t.onTouch(ThreeFinger.POINTER_DOWN, 3, 100f)
        t.onTouch(6, 3, 100f)
        assertFalse(t.onTouch(ThreeFinger.MOVE, 2, 400f))
    }
}
