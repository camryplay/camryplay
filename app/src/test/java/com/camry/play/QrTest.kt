package com.camry.play

import com.camry.play.ui.QR_SIZE
import com.camry.play.ui.qr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class QrTest {
    @Test
    fun drawsFixedPartsAndRefusesTooLong() {
        val d = qr("http://192.168.50.1:8989")
        assertEquals(QR_SIZE, d.size)
        assertEquals("1111111", (0..6).joinToString("") { if (d[0][it]) "1" else "0" })
        qr("a".repeat(53))
        assertThrows(IllegalArgumentException::class.java) { qr("a".repeat(54)) }
        // 设了这个环境变量就把一批码写出来，拿别的程序去认
        val out = System.getenv("QR_OUT") ?: return
        File(out).printWriter().use { w ->
            for (k in 0 until 200) {
                val t = if (k == 0) "http://192.168.50.1:8989"
                else "WIFI:T:WPA;S:Toyota-${"%04X".format(k * 331)};P:${(0 until 16).map { "abcdefghjkmnpqrstuvwxyz23456789"[(k * 7 + it * it * k + it) % 31] }.joinToString("")};;"
                w.println(t + "\t" + qr(t).joinToString("") { r -> r.joinToString("") { if (it) "1" else "0" } })
            }
        }
    }
}
