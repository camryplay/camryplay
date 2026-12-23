package com.camry.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** 起热点的步骤：顺序、起不来时收干净、不碰系统 Wi-Fi 和它的网卡。 */
class HotspotTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private val dir get() = File(tmp.root, "run")

    /** 假的车机：记下发了哪些 root 命令。 */
    private inner class Unit : Hotspot.Outside {
        val commands = ArrayList<String>()
        var failing: String? = null
        var listening = false
        var dhcpJoins = true

        override fun root(cmd: String): String? {
            commands.add(cmd)
            // 建网卡的时候，配置和等 DHCP 的连接必须已经备好
            if (cmd == Hotspot.IFACE_UP) assertTrue(listening && File(dir, "hostapd.conf").exists() && File(dir, "session").exists())
            return if (cmd == failing) "命令没有成功" else null
        }

        override fun listen(socket: File) {
            if (failing == "listen") throw IOException("地址被占了")
            listening = true
        }

        override fun joined() = dhcpJoins
        override fun hangUp() {
            listening = false
        }
    }

    private fun bring(u: Unit, band5: Boolean = true) = Hotspot.bring(dir, "ssid=Toyota-1A2B\n", band5, u)

    @Test
    fun comesUpInOrder() {
        val u = Unit()
        assertNull(bring(u))
        assertEquals(listOf(Hotspot.WAIT, Hotspot.IFACE_UP, Hotspot.HOSTAPD, Hotspot.WIDEN, Hotspot.ADDRESS_UP, Hotspot.ON_AIR, Hotspot.SERVE), u.commands)
        assertTrue(u.listening)
        assertEquals("ssid=Toyota-1A2B\n", File(dir, "hostapd.conf").readText())
    }

    @Test
    fun cleansUpWhenAStepFails() {
        for (step in listOf(Hotspot.IFACE_UP, Hotspot.HOSTAPD, Hotspot.ADDRESS_UP, Hotspot.ON_AIR, Hotspot.SERVE, "dhcp")) {
            val u = Unit()
            u.failing = step
            u.dhcpJoins = step != "dhcp"
            val problem = bring(u)
            assertTrue("$step：$problem", problem != null)
            assertEquals(step, Hotspot.STOP, u.commands.last())
            assertFalse(step, u.listening)
        }
        assertEquals("hostapd 起不来", bring(Unit().apply { failing = Hotspot.HOSTAPD }))
    }

    @Test
    fun touchesNothingWhenItCannotStart() {
        // root 通道本身不通
        var u = Unit()
        u.failing = Hotspot.WAIT
        assertEquals("root 通道用不了：命令没有成功", bring(u))
        assertEquals(1, u.commands.size)
        // 运行目录写不了
        u = Unit()
        u.failing = "listen"
        assertTrue(bring(u)!!.startsWith("写不了运行目录"))
        assertEquals(listOf(Hotspot.WAIT), u.commands)
    }

    @Test
    fun finishesWhatAKilledRunLeft() {
        // 上一次收拾的那段脚本被杀了：session 还在，替它收拾完再起
        dir.mkdirs()
        File(dir, "session").writeText("")
        var u = Unit()
        assertNull(bring(u))
        assertEquals(listOf(Hotspot.WAIT, Hotspot.STOP, Hotspot.IFACE_UP), u.commands.take(3))
        // 上一次收拾完了（session 没了）：不用再收拾
        File(dir, "session").delete()
        u = Unit()
        assertNull(bring(u))
        assertFalse(u.commands.contains(Hotspot.STOP))
        // 刚才那次起到一半 app 就没了（记号还在）：同样先收拾，不然留下的 hostapd 占着网卡，以后都起不来
        u = Unit()
        assertNull(bring(u))
        assertEquals(listOf(Hotspot.WAIT, Hotspot.STOP, Hotspot.IFACE_UP), u.commands.take(3))
    }

    /** 收拾时能认出留下的 hostapd（现在的和 0.1.5 以前的写法），认不出别的，也认不出收拾的脚本自己。 */
    @Test
    fun cleanupFindsOnlyOurHostapd() {
        val find = Regex(Regex("H='([^']+)'").find(Hotspot.STOP)!!.groupValues[1])
        val run = "/data/data/com.gtmc.app.fengyunyx.b819/files/run"
        assertTrue(Hotspot.HOSTAPD.contains("/system/bin/hw/hostapd -B $run/ap/hostapd.conf"))
        assertTrue(find.containsMatchIn("/system/bin/hw/hostapd -B $run/ap/hostapd.conf"))
        assertTrue(find.containsMatchIn("/system/bin/hw/hostapd -B -P $run/ap/hostapd.pid $run/ap/hostapd.conf"))
        for (other in listOf("/system/bin/hostapd /data/misc/wifi/hostapd.conf", "/system/bin/hw/wpa_supplicant -iwlan0", Hotspot.STOP, Hotspot.SERVE)) assertFalse(other, find.containsMatchIn(other))
    }

    /** 投屏中 app 没了：收拾的那段脚本要让芯片恢复扫描，不然系统 Wi-Fi 一直搜不到网。 */
    @Test
    fun everyCleanupLetsTheChipScanAgain() {
        for (c in listOf(Hotspot.SERVE, Hotspot.STOP)) assertTrue(c, c.contains(Hotspot.RESUME))
    }

    /** 停着扫描起热点：按 20 MHz 起，中途不放开。按 40 MHz 起的话 hostapd 要自己扫，停着就起不来。 */
    @Test
    fun nothingScansWhileTheHotspotStarts() {
        assertTrue(Hotspot.IFACE_UP.contains(Hotspot.QUIET))
        for (c in listOf(Hotspot.HOSTAPD, Hotspot.WIDEN, Hotspot.ADDRESS_UP, Hotspot.ON_AIR)) assertFalse(c, c.contains("scansuppress"))
        assertFalse(Hotspot.hostapdConf("bcm1", "x", "password", true).contains("HT40"))
    }

    /** 换不成 40 MHz 不算失败，20 MHz 照样能用；2.4 GHz 不换。 */
    @Test
    fun wideningIsOptional() {
        val u = Unit()
        u.failing = Hotspot.WIDEN
        assertNull(bring(u))
        assertEquals(Hotspot.SERVE, u.commands.last())
        val v = Unit()
        assertNull(bring(v, false))
        assertFalse(v.commands.contains(Hotspot.WIDEN))
    }

    @Test
    fun rootCommandsCarryNothingFromOutside() {
        // 热点名和密码只进配置文件；命令是固定的那几条，里面只有写死的路径和数字
        val all = listOf(Hotspot.WAIT, Hotspot.IFACE_UP, Hotspot.HOSTAPD, Hotspot.WIDEN, Hotspot.ADDRESS_UP, Hotspot.ON_AIR, Hotspot.SERVE, Hotspot.STOP)
        val u = Unit()
        Hotspot.bring(dir, Hotspot.hostapdConf("bcm1", "x; reboot #", "pass\$(reboot)word", true), true, u)
        assertTrue(all.containsAll(u.commands))
        for (c in all) assertFalse(c, c.contains("reboot") || c.contains("Toyota"))
        // 每条都只在 app 自己的目录里动文件
        for (c in listOf(Hotspot.HOSTAPD, Hotspot.SERVE, Hotspot.STOP)) assertTrue(c, c.startsWith("cd /data/data/com.gtmc.app.fengyunyx.b819/files/run "))
    }

    @Test
    fun leavesTheSystemsOwnWifiAlone() {
        // 系统 Wi-Fi 的开关、网卡驱动、wlan0 的状态都不动：wlan0 只在建网卡时当「在哪块芯片上建」用，和读它的地址
        val all = listOf(Hotspot.WAIT, Hotspot.IFACE_UP, Hotspot.HOSTAPD, Hotspot.WIDEN, Hotspot.ADDRESS_UP, Hotspot.ON_AIR, Hotspot.SERVE, Hotspot.STOP)
        for (c in all) for (bad in listOf("svc wifi", "insmod", "rmmod", "unbind", "ifconfig wlan0", "ip link set wlan0", "pkill", "killall")) assertFalse("$bad：$c", c.contains(bad))
        for (c in all - Hotspot.IFACE_UP) assertFalse(c, c.replace(Hotspot.RESUME, "").contains("wlan0"))
        // 这块芯片的固件：删虚拟网卡会死，有一块时再建一块也会死。不删；建之前先看有没有
        for (c in all) assertFalse(c, c.contains("interface_remove"))
        assertEquals(1, Regex("interface_create").findAll(Hotspot.IFACE_UP).count())
        assertTrue(Hotspot.IFACE_UP.indexOf("if [ -z \"\$N\" ]; then /system/bin/wl") > Hotspot.IFACE_UP.indexOf("wl0.*"))
        // 防火墙：加了几条，收拾时就删几条，只认我们自己的网卡
        val added = Regex("tables -w -I (\\S+) 1 (-[io] bcm1 -j ACCEPT)").findAll(Hotspot.ADDRESS_UP).map { it.groupValues[1] + " " + it.groupValues[2] }.toList()
        val removed = Regex("tables -w -D (\\S+) (-[io] bcm1 -j ACCEPT)").findAll(Hotspot.STOP).map { it.groupValues[1] + " " + it.groupValues[2] }.toList()
        assertEquals(4, added.size)
        assertEquals(added, removed)
    }
}
