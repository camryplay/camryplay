package com.camry.play

import com.camry.play.carplay.Plist
import com.camry.play.carplay.Tlv8
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CodecTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** 用 Python 标准库 plistlib 生成的，和我们的实现无关。 */
    private val fixture = hex(
        "62706c6973743030db0102030405060708090a0b0c0d0e0f1011121314151c546e616d6558666561747572657353626967536e6567526f6e536f66" +
            "66527069556c6162656c5464617461546c697374546c6f6e6756546f796f7461125653aee213000001000000000713fffffffffffffffb09082340" +
            "0c000000000000624e3075304f1014000102030405060708090a0b0c0d0e0f10111213a316171810015161d1191a516ba11b4200015f11012c" +
            "78".repeat(300) +
            "0008001f0024002d003100350038003c003f0045004a004f0054005b00600069007200730074007d00820099009d009f00a100a400a600a800ab" +
            "0000000000000201000000000000001d000000000000000000000000000001db",
    )

    @Test
    fun plistReadsWhatAnotherImplementationWrote() {
        @Suppress("UNCHECKED_CAST")
        val d = Plist.decode(fixture) as Map<String, Any?>
        assertEquals("Toyota", d["name"])
        assertEquals(0x5653aee2L, d["features"])
        assertEquals((1L shl 40) + 7, d["big"])
        assertEquals(-5L, d["neg"])
        assertEquals(true, d["on"])
        assertEquals(false, d["off"])
        assertEquals(3.5, d["pi"])
        assertEquals("丰田", d["label"])
        assertArrayEquals(ByteArray(20) { it.toByte() }, d["data"] as ByteArray)
        val list = d["list"] as List<*>
        assertEquals(1L, list[0])
        assertEquals("a", list[1])
        assertArrayEquals(byteArrayOf(0, 1), ((list[2] as Map<*, *>)["k"] as List<*>)[0] as ByteArray)
        assertEquals("x".repeat(300), d["long"])
        assertEquals(listOf("name", "features", "big", "neg", "on", "off", "pi", "label", "data", "list", "long"), d.keys.toList())
    }

    @Test
    fun plistRoundTrips() {
        val v = linkedMapOf<String, Any?>(
            "name" to "Toyota Camry", "label" to "丰田", "n" to 0L, "u8" to 255L, "u16" to 65535L, "u32" to 4294967295L,
            "big" to Long.MAX_VALUE, "neg" to -1L, "t" to true, "f" to false, "none" to null, "r" to 0.25,
            "d" to ByteArray(300) { (it * 7).toByte() }, "empty" to emptyList<Any?>(),
            "many" to List(400) { it.toLong() }, "nested" to mapOf("a" to listOf(mapOf("b" to "c"))),
        )
        val bytes = Plist.encode(v)
        @Suppress("UNCHECKED_CAST")
        val back = Plist.decode(bytes) as Map<String, Any?>
        assertEquals(v.keys.toList(), back.keys.toList())
        for ((k, x) in v) {
            if (x is ByteArray) assertArrayEquals(x, back[k] as ByteArray) else assertEquals(k, x, back[k])
        }
        assertNull(back["none"])
        // 留一份给别的实现去读（见 README 的核对方法）
        File("build/plist-roundtrip.bin").apply { parentFile.mkdirs() }.writeBytes(bytes)
    }

    @Test
    fun plistRejectsDamagedInputWithoutCrashing() {
        var bad = 0
        fun probe(b: ByteArray) {
            try {
                Plist.decode(b)
            } catch (e: Plist.Bad) {
                bad++
            }
        }
        for (n in 0 until fixture.size step 3) probe(fixture.copyOf(n))
        for (i in fixture.indices) {
            for (x in intArrayOf(0xff, 0x00, 0xaf, 0xdf, 0x5f, 0x1f)) probe(fixture.clone().also { it[i] = x.toByte() })
        }
        assertTrue(bad > 500)
        // 自己引用自己的数组：不能无限展开
        val loop = Plist.encode(listOf(listOf<Any?>())).clone()
        loop[loop.indexOf(0xA0.toByte())] = 0xA1.toByte()
        try {
            Plist.decode(hex("62706c6973743030a1000800000000000001010000000000000001000000000000000000000000000000" + "0a"))
            fail("应该拒绝")
        } catch (e: Plist.Bad) {
        }
    }

    @Test
    fun tlv8SplitsAndJoinsLongValues() {
        val long = ByteArray(600) { it.toByte() }
        val exact = ByteArray(255) { 7 }
        val b = Tlv8.encode(6 to byteArrayOf(1), 3 to long, 4 to exact, 4 to byteArrayOf(9), 5 to ByteArray(0))
        // 600 字节拆成 255 + 255 + 90
        assertEquals(6, b[0].toInt()); assertEquals(1, b[1].toInt())
        assertEquals(3, b[3].toInt()); assertEquals(255, b[4].toInt() and 0xff)
        val m = Tlv8.decode(b)
        assertArrayEquals(byteArrayOf(1), m[6])
        assertArrayEquals(long, m[3])
        assertEquals(0, m[5]!!.size)
        // 正好 255 字节的值后面跟一个空段收尾，所以下一个同类型的项不会被并进来
        assertArrayEquals(byteArrayOf(9), m[4])
        try {
            Tlv8.decode(byteArrayOf(1, 5, 0))
            fail("应该拒绝")
        } catch (e: IllegalArgumentException) {
        }
    }

    @Test
    fun hotspotConfigAndLeaseLines() {
        val conf = Hotspot.hostapdConf("wlan0", "/data/data/x/files/ap", "Toyota-1A2B", "abcdefgh23456789", true)
        assertTrue(conf.contains("\nssid=Toyota-1A2B\n") && conf.contains("\nchannel=149\n") && conf.contains("\nwpa_passphrase=abcdefgh23456789\n"))
        assertTrue(conf.contains("rsn_pairwise=CCMP") && !conf.contains("TKIP"))
        assertTrue(Hotspot.hostapdConf("wlan0", "/d", "s", "12345678", false).contains("\nhw_mode=g\nchannel=6\n"))
        try {
            Hotspot.hostapdConf("wlan0", "/d", "a\nwpa=0", "12345678", true)   // 不能让热点名里带进别的配置行
            fail("应该拒绝")
        } catch (e: IllegalArgumentException) {
        }
        val l = Hotspot.parseLease("A 192.168.50.2 02:00:00:00:00:0a Wei 的 iPhone")!!
        assertEquals("192.168.50.2", l.ip)
        assertEquals("02:00:00:00:00:0a", l.mac)
        assertEquals("Wei 的 iPhone", l.host)
        assertEquals("", Hotspot.parseLease("A 192.168.50.3 02:00:00:00:00:0b")!!.host)
        assertNull(Hotspot.parseLease("X 192.168.50.3 02:00:00:00:00:0b"))
        assertNull(Hotspot.parseLease("A 192.168.50.3"))
    }
}
