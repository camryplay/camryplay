package com.camry.play.carplay

import java.io.ByteArrayOutputStream

/**
 * 配对消息用的 TLV8：一个字节类型、一个字节长度、内容。
 * 内容超过 255 字节时拆成相邻的几段，类型相同；读的时候拼回去。
 */
object Tlv8 {
    fun decode(b: ByteArray): Map<Int, ByteArray> {
        val out = LinkedHashMap<Int, ByteArrayOutputStream>()
        var p = 0
        var last = -1
        var lastFull = false
        while (p < b.size) {
            if (p + 2 > b.size) throw IllegalArgumentException("TLV8 截断")
            val type = b[p].toInt() and 0xff
            val len = b[p + 1].toInt() and 0xff
            if (p + 2 + len > b.size) throw IllegalArgumentException("TLV8 截断")
            // 只有紧跟在一段写满 255 字节的同类型后面，才算同一项的续段。
            val into = if (type == last && lastFull) out[type]!! else ByteArrayOutputStream(len).also { out[type] = it }
            into.write(b, p + 2, len)
            last = type
            lastFull = len == 255
            p += 2 + len
        }
        val r = LinkedHashMap<Int, ByteArray>(out.size * 2)
        for ((k, v) in out) r[k] = v.toByteArray()
        return r
    }

    /** 参数是一对一对的：类型，内容。 */
    fun encode(vararg items: Pair<Int, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream(64)
        for ((type, v) in items) {
            var p = 0
            do {
                val n = minOf(255, v.size - p)
                out.write(type)
                out.write(n)
                out.write(v, p, n)
                p += n
            } while (p < v.size || n == 255)
        }
        return out.toByteArray()
    }
}
