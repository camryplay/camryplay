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
