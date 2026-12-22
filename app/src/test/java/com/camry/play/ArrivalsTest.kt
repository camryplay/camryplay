package com.camry.play

import com.camry.play.carplay.Arrivals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 断声时分不分得清：手机停了、晚到了、丢了、重新计时。 */
class ArrivalsTest {
    private val a = Arrivals(1000)          // 时钟定成 1000，一个数就是一毫秒
    private val buf = ByteArray(16)

    private fun packet(seq: Int, time: Int, now: Long) {
        buf[4] = (seq shr 8).toByte()
        buf[5] = seq.toByte()
        for (i in 0..3) buf[6 + i] = (time shr 24 - 8 * i).toByte()
        a.packet(buf, 2, now)
        a.done(now + 3)
    }

    /** 从序号 65530、时间快到头开始，两个都会绕回去。 */
    private fun steady() { for (i in 0..9) packet(65530 + i and 0xffff, -100 + i * 20, 5000L + i * 20) }

    @Test
    fun steadyPacketsAreOnTime() {
        steady()
        assertEquals(listOf(20, 20, 0, 0, 3), listOf(a.waited, a.phone, a.lost, a.late, a.busy))
        assertFalse(a.paused)
    }

    @Test
    fun aLatePacketIsNotAPause() {
        steady()
        packet(4, 100, 5180 + 420)
        assertEquals(listOf(420, 20, 0, 400), listOf(a.waited, a.phone, a.lost, a.late))
        assertFalse(a.paused)
        // 后面的一下子到齐，就不晚了
        for (i in 1..20) packet(4 + i, 100 + i * 20, 5600)
        assertEquals(0, a.late)
        assertTrue(a.describe(7).contains("缓冲剩 7 毫秒"))
    }

    @Test
    fun aPauseMovesThePhonesClockToo() {
        steady()
        packet(4, 80 + 800, 5180 + 810)
        assertEquals(listOf(810, 800, 0, 10), listOf(a.waited, a.phone, a.lost, a.late))
        assertTrue(a.paused)
    }

    @Test
    fun lostPacketsAreCounted() {
        steady()
        packet(4 + 15, 80 + 320, 5180 + 320)
        assertEquals(15, a.lost)
        assertFalse(a.paused)
    }

    @Test
    fun aRestartedClockIsSaidSo() {
        steady()
        packet(4, -5_000_000, 5200)
        assertEquals(-1, a.phone)
        assertFalse(a.paused)
        packet(5, -5_000_000 + 20, 5220)
        assertEquals(0, a.late)
        assertEquals(20, a.phone)
    }
}
