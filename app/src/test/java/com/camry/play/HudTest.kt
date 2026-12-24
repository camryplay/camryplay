package com.camry.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导航动作到仪表图标的对应，以及转向什么时候上 HUD、什么时候收回。 */
class HudTest {
    @Test
    fun maneuversMapToBothIconSets() {
        assertTrue(Turns.known(0) && Turns.known(53))
        assertFalse(Turns.known(54) || Turns.known(-1))
        // 高德是图标号加 1000，腾讯是它自己的编号
        assertEquals(listOf(1002, 2), listOf(Turns.code(1, true), Turns.code(1, false)))      // 左转
        assertEquals(listOf(1003, 3), listOf(Turns.code(2, true), Turns.code(2, false)))      // 右转
        assertEquals(listOf(1009, 1), listOf(Turns.code(3, true), Turns.code(3, false)))      // 直行
        assertEquals(listOf(1008, 4), listOf(Turns.code(4, true), Turns.code(4, false)))      // 掉头
        assertEquals(listOf(1012, 51), listOf(Turns.code(6, true), Turns.code(6, false)))     // 进环岛
        assertEquals(listOf(1012, 51), listOf(Turns.code(7, true), Turns.code(7, false)))     // 出环岛：和进环岛同一个图标
        assertEquals(listOf(1005, 28), listOf(Turns.code(8, true), Turns.code(8, false)))     // 下匝道按靠右
        assertEquals(listOf(1009, 1), listOf(Turns.code(9, true), Turns.code(9, false)))      // 上匝道：方向不明，按直行
        assertEquals(listOf(1008, 4), listOf(Turns.code(19, true), Turns.code(19, false)))    // 环岛掉头按掉头
        assertEquals(listOf(1015, 60), listOf(Turns.code(12, true), Turns.code(12, false)))   // 到达
        assertEquals(listOf(1004, 18), listOf(Turns.code(13, true), Turns.code(13, false)))   // 靠左
        assertEquals(listOf(1005, 20), listOf(Turns.code(23, true), Turns.code(23, false)))   // 高速出口在右
        assertEquals(listOf(1012, 51), listOf(Turns.code(30, true), Turns.code(30, false)))   // 环岛第 3 个出口：也是同一个
        assertEquals(listOf(1012, 51), listOf(Turns.code(46, true), Turns.code(46, false)))
        assertEquals(listOf(1006, 30), listOf(Turns.code(47, true), Turns.code(47, false)))   // 左后
        assertEquals(listOf(1005, 28), listOf(Turns.code(53, true), Turns.code(53, false)))   // 换高速靠右
        // 认识的动作都有图标；不认识的是「无效」
        for (m in 0..53) {
            assertTrue("动作 $m", Turns.code(m, true) in 1001..1028)
            assertTrue("动作 $m", Turns.code(m, false) in 1..90)
        }
        assertEquals(listOf(1000, 0), listOf(Turns.code(99, true), Turns.code(99, false)))
        // 环岛一定带非 0 的出口序号（是 0 的话 HUD 只画普通箭头），别的动作是 0
        // 环岛（进、出、第 n 个出口）一律是同一个图标；高德的 1011、腾讯的 5 在实车上只画普通箭头，不能用
        for (m in 0..53) {
            val roundabout = m == 6 || m == 7 || m in 28..46
            assertEquals("动作 $m", roundabout, Turns.code(m, true) == 1012)
            assertEquals("动作 $m", roundabout, Turns.code(m, false) == 51)
            assertTrue("动作 $m", Turns.code(m, true) != 1011 && Turns.code(m, false) != 5)
        }
    }

    private class Seen : HudFeed.Out {
        val all = ArrayList<String>()
        override fun turn(maneuver: Int, distance: Int, road: String) { all.add("turn $maneuver $distance $road") }
        override fun clear(why: String) { all.add("clear $why") }
        fun take(): List<String> = ArrayList(all).also { all.clear() }
    }

    /** 每次都等到新转向稳定了再看结果。 */
    private class Settled(out: HudFeed.Out) {
        private val hud = HudFeed(out)
        private var now = 1000L
        fun update(active: Boolean, step: Int, maneuver: Int, distance: Int, road: String, speed: Int, lead: IntArray) {
            now += 1000
            val wait = hud.update(active, step, maneuver, distance, road, speed, lead, now)
            if (wait > 0) assertEquals(0L, hud.update(active, step, maneuver, distance, road, speed, lead, now + wait))
        }
        fun stop(why: String) = hud.stop(why)
    }

    /** 新转向稳定半秒才认；这期间原来的箭头不动，来回变就重新数，变回原来的就当没发生过。 */
    @Test
    fun newTurnMustSettle() {
        val seen = Seen()
        val hud = HudFeed(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        // 刚连上时连着换编号，只认最后一个
        assertEquals(500L, hud.update(true, 0, 2, 26, "海秀路", 0, lead, 1000))
        assertEquals(500L, hud.update(true, 1, 2, 26, "海秀路", 0, lead, 1030))
        assertEquals(500L, hud.update(true, 2, 2, 50, "海秀路", 0, lead, 1070))
        assertEquals(100L, hud.update(true, 2, 2, 50, "海秀路", 0, lead, 1470))
        assertEquals(emptyList<String>(), seen.take())
        assertEquals(0L, hud.update(true, 2, 2, 50, "海秀路", 0, lead, 1570))
        assertEquals(listOf("turn 2 50 海秀路"), seen.take())
        // 闪一下别的转向又变回来：HUD 上什么都没动，后面的距离照常更新
        assertEquals(500L, hud.update(true, 3, 1, 900, "人民路", 0, lead, 2000))
        assertEquals(0L, hud.update(true, 2, 2, 40, "海秀路", 0, lead, 2100))
        assertEquals(listOf("turn 2 40 海秀路"), seen.take())
        // 再换过去要从头数
        assertEquals(500L, hud.update(true, 3, 1, 900, "人民路", 0, lead, 2600))
        assertEquals(0L, hud.update(true, 3, 1, 900, "人民路", 0, lead, 3100))
        assertEquals(listOf("clear 转向还远"), seen.take())
        // 导航结束不用等
        hud.update(true, 3, 1, 100, "人民路", 0, lead, 4000)
        hud.update(false, 3, 1, 100, "人民路", 0, lead, 4010)
        assertEquals(listOf("turn 1 100 人民路", "clear 没在导航或者开关关了"), seen.take())
    }

    /** 朋友车上 2026-12-23 的两处：转完弯车慢，HUD 空了 6.5 秒和 12.5 秒，提速或走近了才又显示。应该直接换成下一个。 */
    @Test
    fun noGapAfterASlowTurn() {
        val seen = Seen()
        val hud = Settled(seen)
        val lead = intArrayOf(300, 700, 1000, 1500)
        // 转弯之前一直开 55 上下
        for (i in 0 until 40) hud.update(true, 69, 2, 2000 - i * 15, "季景路", 55, lead)
        assertEquals(emptyList<String>(), seen.take())
        hud.update(true, 70, 2, 13, "季景路", 30, lead)
        hud.update(true, 73, 2, 567, "香山路", 30, lead)
        hud.update(true, 73, 2, 479, "香山路", 46, lead)
        hud.update(true, 73, 2, 7, "香山路", 30, lead)
        hud.update(true, 76, 2, 435, "无名道路", 30, lead)
        assertEquals(listOf("turn 2 13 季景路", "turn 2 567 香山路", "turn 2 479 香山路", "turn 2 7 香山路", "turn 2 435 无名道路"), seen.take())
        // 真的还远的照样收回
        hud.update(true, 77, 1, 1800, "环山南路", 30, lead)
        assertEquals(listOf("clear 转向还远"), seen.take())
    }

    /** 同一个转向的距离突然变大：重新判断。小的来回不算；离得远时按四分之一算。 */
    @Test
    fun distanceJumpStartsOver() {
        val seen = Seen()
        val hud = Settled(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        hud.update(true, 1, 2, 120, "海秀路", 0, lead)
        hud.update(true, 1, 2, 170, "海秀路", 0, lead)          // 只多了 50：还显示着
        assertEquals(listOf("turn 2 120 海秀路", "turn 2 170 海秀路"), seen.take())
        hud.update(true, 1, 2, 700, "海秀路", 0, lead)
        assertEquals(listOf("clear 转向还远"), seen.take())
        hud.update(true, 1, 2, 140, "海秀路", 0, lead)
        assertEquals(listOf("turn 2 140 海秀路"), seen.take())
        // 时速 130 时 800 米已经显示了，多 200（正好四分之一）不算突然变大；多了就算，1000 米以外收回
        hud.update(true, 2, 1, 800, "机场路", 130, lead)
        hud.update(true, 2, 1, 1000, "机场路", 130, lead)
        assertEquals(listOf("turn 1 800 机场路", "turn 1 1000 机场路"), seen.take())
        hud.update(true, 2, 1, 1251, "机场路", 130, lead)
        assertEquals(listOf("clear 转向还远"), seen.take())
    }

    /** 手机先给动作、后给距离：等距离到了再决定，不显示 0 米，也不因此把还远的转向提前显示出来。 */
    @Test
    fun waitsForTheDistance() {
        val seen = Seen()
        val hud = Settled(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        hud.update(true, 0, 2, -1, "海秀路", 0, lead)
        hud.update(true, 0, 2, 900, "海秀路", 0, lead)
        assertEquals(emptyList<String>(), seen.take())
        hud.update(true, 0, 2, 26, "海秀路", 0, lead)
        assertEquals(listOf("turn 2 26 海秀路"), seen.take())
        // 换转向，距离晚到：原来的先留着，知道还远了才收回
        hud.update(true, 1, 1, -1, "人民路", 0, lead)
        assertEquals(emptyList<String>(), seen.take())
        hud.update(true, 1, 1, 900, "人民路", 0, lead)
        assertEquals(listOf("clear 转向还远"), seen.take())
    }

    /** 到了 0 米就收回，在 0 附近来回跳也不再显示；换了转向、或者其实还远，才重新算。 */
    @Test
    fun goesAwayAtTheJunction() {
        val seen = Seen()
        val hud = Settled(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        hud.update(true, 0, 2, 10, "海秀路", 0, lead)
        hud.update(true, 0, 2, 0, "海秀路", 0, lead)
        hud.update(true, 0, 2, 6, "海秀路", 0, lead)
        hud.update(true, 0, 2, 0, "海秀路", 0, lead)
        assertEquals(listOf("turn 2 10 海秀路", "clear 到路口了"), seen.take())
        // 下一个转向很近：照常显示
        hud.update(true, 1, 1, 80, "人民路", 0, lead)
        assertEquals(listOf("turn 1 80 人民路"), seen.take())
        // 一上来就是 0：不显示。后来说还远：不显示，进了提前距离才显示
        hud.update(true, 2, 2, 0, "解放路", 0, lead)
        hud.update(true, 2, 2, 900, "解放路", 0, lead)
        assertEquals(listOf("clear 到路口了"), seen.take())
        hud.update(true, 2, 2, 140, "解放路", 0, lead)
        assertEquals(listOf("turn 2 140 解放路"), seen.take())
        // 导航重新开始，编号一样也不受上一次影响
        hud.update(true, 2, 2, 0, "解放路", 0, lead)
        hud.stop("投屏断了")
        seen.take()
        hud.update(true, 2, 2, 30, "解放路", 0, lead)
        assertEquals(listOf("turn 2 30 解放路"), seen.take())
    }

    @Test
    fun turnAppearsAtTheLeadDistanceAndFollowsTheRoute() {
        val seen = Seen()
        val hud = Settled(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        // 时速 60：提前 300 米。还远：不显示
        hud.update(true, 3, 1, 800, "人民路", 60, lead)
        hud.update(true, 3, 1, 301, "人民路", 60, lead)
        assertEquals(emptyList<String>(), seen.take())
        // 进了 300 米：显示。之后距离变一次更新一次，没变不重发
        hud.update(true, 3, 1, 300, "人民路", 60, lead)
        hud.update(true, 3, 1, 300, "人民路", 60, lead)
        hud.update(true, 3, 1, 250, "人民路", 60, lead)
        assertEquals(listOf("turn 1 300 人民路", "turn 1 250 人民路"), seen.take())
        // 已经显示了，车速降下来（提前距离变成 150 米）也不收回
        hud.update(true, 3, 1, 240, "人民路", 20, lead)
        assertEquals(listOf("turn 1 240 人民路"), seen.take())
        // 路名变了也算变了
        hud.update(true, 3, 1, 240, "人民南路", 20, lead)
        assertEquals(listOf("turn 1 240 人民南路"), seen.take())

        // 换到下一个转向，还远：收回，只收一次
        hud.update(true, 4, 2, 900, "解放路", 60, lead)
        hud.update(true, 4, 2, 850, "解放路", 60, lead)
        assertEquals(listOf("clear 转向还远"), seen.take())
        hud.update(true, 4, 2, 280, "解放路", 60, lead)
        assertEquals(listOf("turn 2 280 解放路"), seen.take())
        // 换到下一个转向，已经很近：直接换成新的，中间不清
        hud.update(true, 5, 29, 80, "环岛路", 60, lead)
        assertEquals(listOf("turn 29 80 环岛路"), seen.take())
        hud.update(true, 6, 6, 60, "", 60, lead)
        assertEquals(listOf("turn 6 60 "), seen.take())

        // 手机发了不认识的动作：收回。回到认识的，又在提前距离内：重新显示
        hud.update(true, 6, 99, 50, "", 60, lead)
        assertEquals(listOf("clear 不认识的动作"), seen.take())
        hud.update(true, 6, 6, 40, "", 60, lead)
        assertEquals(listOf("turn 6 40 "), seen.take())

        // 导航结束或者关了开关：收回一次。没显示的时候结束什么都不发
        hud.update(false, 6, 6, 40, "", 60, lead)
        hud.update(false, -1, -1, 0, "", 60, lead)
        hud.stop("投屏断了")
        assertEquals(listOf("clear 没在导航或者开关关了"), seen.take())

        // 重新开始导航，同一个编号的转向不会因为上一次显示过就直接显示
        hud.update(true, 6, 1, 2000, "机场路", 130, lead)
        assertEquals(emptyList<String>(), seen.take())
        // 时速 130：提前 1000 米
        hud.update(true, 6, 1, 1000, "机场路", 130, lead)
        assertEquals(listOf("turn 1 1000 机场路"), seen.take())
    }

    /** 全程常驻：再远也显示，到 0 米不收回，换转向时直接换、中间不清；导航结束才收回。 */
    @Test
    fun alwaysOnNeverLeavesAGap() {
        val seen = Seen()
        val hud = HudFeed(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        var now = 1000L
        fun go(step: Int, maneuver: Int, distance: Int, always: Boolean = true, active: Boolean = true) {
            now += 1000
            val wait = hud.update(active, step, maneuver, distance, "路$step", 60, lead, now, always)
            if (wait > 0) hud.update(active, step, maneuver, distance, "路$step", 60, lead, now + wait, always)
        }
        go(1, 1, 12000)
        go(1, 1, 40)
        go(1, 1, 0)
        assertEquals(listOf("turn 1 12000 路1", "turn 1 40 路1", "turn 1 0 路1"), seen.take())
        // 新转向的距离还没到、或者先报 0：原来的不动
        go(2, 2, -1)
        go(2, 2, 0)
        assertEquals(emptyList<String>(), seen.take())
        go(2, 2, 8000)
        assertEquals(listOf("turn 2 8000 路2"), seen.take())
        // 半路关掉常驻：还远就收回；再打开马上回来
        go(2, 2, 7000, always = false)
        go(2, 2, 6900)
        assertEquals(listOf("clear 转向还远", "turn 2 6900 路2"), seen.take())
        go(2, 2, 6800, active = false)
        assertEquals(listOf("clear 没在导航或者开关关了"), seen.take())
    }
}
