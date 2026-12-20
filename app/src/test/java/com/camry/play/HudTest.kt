package com.camry.play

import com.camry.play.carplay.Iap2Session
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
        assertEquals(listOf(1011, 5), listOf(Turns.code(6, true), Turns.code(6, false)))      // 进环岛
        assertEquals(listOf(1012, 5), listOf(Turns.code(7, true), Turns.code(7, false)))      // 出环岛
        assertEquals(listOf(1015, 60), listOf(Turns.code(12, true), Turns.code(12, false)))   // 到达
        assertEquals(listOf(1004, 10), listOf(Turns.code(13, true), Turns.code(13, false)))   // 靠左
        assertEquals(listOf(1005, 20), listOf(Turns.code(23, true), Turns.code(23, false)))   // 高速出口在右
        assertEquals(listOf(1011, 5), listOf(Turns.code(30, true), Turns.code(30, false)))    // 环岛第 3 个出口
        assertEquals(listOf(1006, 30), listOf(Turns.code(47, true), Turns.code(47, false)))   // 左后
        assertEquals(listOf(1005, 20), listOf(Turns.code(53, true), Turns.code(53, false)))   // 换高速靠右
        // 认识的动作都有图标；不认识的是「无效」
        for (m in 0..53) {
            assertTrue("动作 $m", Turns.code(m, true) in 1001..1028)
            assertTrue("动作 $m", Turns.code(m, false) in 1..90)
        }
        assertEquals(listOf(1000, 0), listOf(Turns.code(99, true), Turns.code(99, false)))
        assertEquals(listOf(1000, 0), listOf(Turns.none(true), Turns.none(false)))
        // 环岛一定带非 0 的出口序号（是 0 的话 HUD 只画普通箭头），别的动作是 0
        for (m in 0..53) assertEquals("动作 $m", Iap2Session.isRoundabout(m), Turns.exit(m) > 0)
        assertEquals(listOf(1, 1, 1, 1, 3, 19), listOf(6, 7, 19, 28, 30, 46).map { Turns.exit(it) })
    }

    private class Seen : HudFeed.Out {
        val all = ArrayList<String>()
        override fun turn(maneuver: Int, distance: Int, road: String, exit: Int) { all.add("turn $maneuver $distance $road $exit") }
        override fun clear() { all.add("clear") }
        fun take(): List<String> = ArrayList(all).also { all.clear() }
    }

    @Test
    fun turnAppearsAtTheLeadDistanceAndFollowsTheRoute() {
        val seen = Seen()
        val hud = HudFeed(seen)
        val lead = intArrayOf(150, 300, 600, 1000)
        // 时速 60：提前 300 米。还远：不显示
        hud.update(true, 3, 1, 800, "人民路", 60, lead)
        hud.update(true, 3, 1, 301, "人民路", 60, lead)
        assertEquals(emptyList<String>(), seen.take())
        // 进了 300 米：显示。之后距离变一次更新一次，没变不重发
        hud.update(true, 3, 1, 300, "人民路", 60, lead)
        hud.update(true, 3, 1, 300, "人民路", 60, lead)
        hud.update(true, 3, 1, 250, "人民路", 60, lead)
        assertEquals(listOf("turn 1 300 人民路 0", "turn 1 250 人民路 0"), seen.take())
        // 已经显示了，车速降下来（提前距离变成 150 米）也不收回
        hud.update(true, 3, 1, 240, "人民路", 20, lead)
        assertEquals(listOf("turn 1 240 人民路 0"), seen.take())
        // 路名变了也算变了
        hud.update(true, 3, 1, 240, "人民南路", 20, lead)
        assertEquals(listOf("turn 1 240 人民南路 0"), seen.take())

        // 换到下一个转向，还远：收回，只收一次
        hud.update(true, 4, 2, 900, "解放路", 60, lead)
        hud.update(true, 4, 2, 850, "解放路", 60, lead)
        assertEquals(listOf("clear"), seen.take())
        hud.update(true, 4, 2, 280, "解放路", 60, lead)
        assertEquals(listOf("turn 2 280 解放路 0"), seen.take())
        // 换到下一个转向，已经很近：直接换成新的，中间不清；环岛带出口序号
        hud.update(true, 5, 29, 80, "环岛路", 60, lead)
        assertEquals(listOf("turn 29 80 环岛路 2"), seen.take())
        hud.update(true, 6, 6, 60, "", 60, lead)
        assertEquals(listOf("turn 6 60  1"), seen.take())

        // 手机发了不认识的动作：收回。回到认识的，又在提前距离内：重新显示
        hud.update(true, 6, 99, 50, "", 60, lead)
        assertEquals(listOf("clear"), seen.take())
        hud.update(true, 6, 6, 40, "", 60, lead)
        assertEquals(listOf("turn 6 40  1"), seen.take())

        // 导航结束或者关了开关：收回一次。没显示的时候结束什么都不发
        hud.update(false, 6, 6, 40, "", 60, lead)
        hud.update(false, -1, -1, 0, "", 60, lead)
        hud.stop()
        assertEquals(listOf("clear"), seen.take())

        // 重新开始导航，同一个编号的转向不会因为上一次显示过就直接显示
        hud.update(true, 6, 1, 2000, "机场路", 130, lead)
        assertEquals(emptyList<String>(), seen.take())
        // 时速 130：提前 1000 米
        hud.update(true, 6, 1, 1000, "机场路", 130, lead)
        assertEquals(listOf("turn 1 1000 机场路 0"), seen.take())
    }
}
