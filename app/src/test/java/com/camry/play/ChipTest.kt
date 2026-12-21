package com.camry.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 打开鉴权芯片节点的步骤：权限放开了一定改回去，改之前一定先记下来。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class ChipTest {
    private val store = RuntimeEnvironment.getApplication().getSharedPreferences("undo-chip", 0)
    private val undo = Undo(store, "boot-a")
    private val commands = ArrayList<String>()

    /** 假的节点：权限是 666 才打得开；root 通道可以设成坏的。 */
    private var mode = 0b110_110_000
    private var rootBroken = false
    private var nodeBroken = false
    private val root = { cmd: String ->
        commands.add(cmd)
        if (rootBroken) "找不到原厂服务" else {
            // 去放开权限的时候，记录必须已经落盘了
            if (cmd == "chmod 666 /dev/i2c-1") assertEquals(listOf("chmod 660 /dev/i2c-1"), Undo(store, "boot-a").pending().map { it.command })
            mode = cmd.split(' ')[1].toInt(8)
            null
        }
    }
    private val open = { !nodeBroken && mode == 0b110_110_110 }
    private fun run() = Chip.open(undo, { mode }, root, open)

    @Test
    fun opensThroughRootAndPutsThePermissionBack() {
        assertNull(run())
        assertEquals(listOf("chmod 666 /dev/i2c-1", "chmod 660 /dev/i2c-1"), commands)
        assertEquals(0b110_110_000, mode)
        assertTrue(undo.pending().isEmpty())
    }

    @Test
    fun leavesPermissionAloneWhenTheNodeAlreadyOpens() {
        mode = 0b110_110_110
        assertNull(run())
        assertTrue(commands.isEmpty())
        assertTrue(undo.pending().isEmpty())
    }

    @Test
    fun putsThePermissionBackEvenWhenTheNodeWillNotOpen() {
        nodeBroken = true
        assertEquals("节点打不开", run())
        assertEquals(0b110_110_000, mode)
        assertTrue(undo.pending().isEmpty())
        // 没有这个节点：什么都不改
        commands.clear()
        assertEquals("找不到鉴权芯片节点", Chip.open(undo, { -1 }, root, open))
        assertTrue(commands.isEmpty())
    }

    @Test
    fun finishesWhatAnEarlierRunLeftBehind() {
        // 上一次放开以后被杀了：节点还是 666，记录还在
        undo.note(Undo.I2C, 0b110_110_000)
        mode = 0b110_110_110
        assertNull(run())
        // 先改回去，再照常走一遍
        assertEquals(listOf("chmod 660 /dev/i2c-1", "chmod 666 /dev/i2c-1", "chmod 660 /dev/i2c-1"), commands)
        assertEquals(0b110_110_000, mode)
        assertTrue(undo.pending().isEmpty())
    }

    @Test
    fun keepsTheRecordWhileRootIsDown() {
        rootBroken = true
        assertEquals("放不开节点权限：找不到原厂服务", run())
        // 改回去的那条也没发成：记录留着，root 通道好了以后先把它做掉
        assertEquals(1, undo.pending().size)
        rootBroken = false
        commands.clear()
        assertNull(run())
        assertEquals("chmod 660 /dev/i2c-1", commands.first())
        assertTrue(undo.pending().isEmpty())
    }
}
