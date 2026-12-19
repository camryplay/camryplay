package com.camry.play.carplay

import java.io.ByteArrayOutputStream

/**
 * 二进制 plist（bplist00）的读写，只做投屏控制面用得到的类型。
 * 值用普通的 Kotlin 类型表示：Boolean、Long、Double、String、ByteArray、List、Map<String, …>。
 * 读的内容来自手机，所以每个偏移和长度都检查，嵌套深度和对象个数有上限。
 */
object Plist {
    class Bad(msg: String) : Exception(msg)

    private const val MAX_OBJECTS = 100_000
    private const val MAX_DEPTH = 32

    // ---------------------------------------------------------------- 读

    fun decode(b: ByteArray): Any? {
        if (b.size < 40 || String(b, 0, 8, Charsets.US_ASCII) != "bplist00") throw Bad("不是 bplist00")
        val t = b.size - 32
        val offSize = b[t + 6].toInt()
        val refSize = b[t + 7].toInt()
        val count = long(b, t + 8, 8)
        val top = long(b, t + 16, 8)
        val table = long(b, t + 24, 8)
        if (offSize !in 1..8 || refSize !in 1..8 || count < 1 || count > MAX_OBJECTS || top >= count) throw Bad("尾部不对")
        if (table < 8 || table + count * offSize > t) throw Bad("偏移表越界")
        return Reader(b, offSize, refSize, count.toInt(), table.toInt(), t).read(top.toInt(), 0)
    }

    private fun long(b: ByteArray, at: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = v shl 8 or (b[at + i].toLong() and 0xff)
        return v
    }

    private class Reader(val b: ByteArray, val offSize: Int, val refSize: Int, val count: Int, val table: Int, val end: Int) {
        private var visited = 0

        fun read(index: Int, depth: Int): Any? {
            if (depth > MAX_DEPTH) throw Bad("嵌套太深")
            // 容器可以互相引用，不设上限的话一个很小的包就能展开成天文数字。
            if (++visited > MAX_OBJECTS) throw Bad("对象太多")
            if (index < 0 || index >= count) throw Bad("对象编号越界")
            val at = long(b, table + index * offSize, offSize)
            if (at < 8 || at >= table) throw Bad("对象偏移越界")
            var p = at.toInt()
            val marker = b[p].toInt() and 0xff
            val kind = marker shr 4
            var n = marker and 15
            p++
            if (kind == 0) return when (marker) {
                0x00 -> null
                0x08 -> false
                0x09 -> true
                else -> throw Bad("不认识的标记 $marker")
            }
            if (kind == 1) return int(p, 1 shl n)
            if (kind == 2 || kind == 3) {
                need(p, 1 shl n)
                return when (n) {
                    2 -> java.lang.Float.intBitsToFloat(long(b, p, 4).toInt()).toDouble()
                    3 -> java.lang.Double.longBitsToDouble(long(b, p, 8))
                    else -> throw Bad("实数长度不对")
                }
            }
            if (kind == 8) return int(p, n + 1)
            // 其余类型都带个数；个数是 15 时后面跟一个整数对象。
            if (n == 15) {
                need(p, 1)
                val m = b[p].toInt() and 0xff
                if (m shr 4 != 1) throw Bad("长度不是整数")
                val size = 1 shl (m and 15)
                val v = int(p + 1, size)
                if (v < 0 || v > b.size) throw Bad("长度越界")
                n = v.toInt()
                p += 1 + size
            }
            when (kind) {
                4 -> {
                    need(p, n)
                    return b.copyOfRange(p, p + n)
                }
                5 -> {
                    need(p, n)
                    return String(b, p, n, Charsets.US_ASCII)
                }
                6 -> {
                    need(p, n * 2)
                    return String(b, p, n * 2, Charsets.UTF_16BE)
                }
                10 -> {
                    need(p, n * refSize)
                    val list = ArrayList<Any?>(n)
                    for (i in 0 until n) list.add(read(long(b, p + i * refSize, refSize).toInt(), depth + 1))
                    return list
                }
                13 -> {
                    need(p, n * refSize * 2)
                    val map = LinkedHashMap<String, Any?>(n * 2)
                    for (i in 0 until n) {
                        val k = read(long(b, p + i * refSize, refSize).toInt(), depth + 1) as? String ?: throw Bad("字典的键不是字符串")
                        map[k] = read(long(b, p + (n + i) * refSize, refSize).toInt(), depth + 1)
                    }
                    return map
                }
            }
            throw Bad("不认识的标记 $marker")
        }

        private fun need(p: Int, n: Int) {
            if (n < 0 || p + n > table) throw Bad("对象越界")
        }

        private fun int(p: Int, size: Int): Long {
            if (size > 16) throw Bad("整数太长")
            need(p, size)
            // 16 字节的整数只取低 8 字节。
            return if (size == 16) long(b, p + 8, 8) else long(b, p, size)
        }
    }

    // ---------------------------------------------------------------- 写

    fun encode(root: Any?): ByteArray {
        val objects = ArrayList<Any?>()
        val refs = ArrayList<IntArray?>()
        flatten(root, objects, refs, 0)
        val refSize = if (objects.size < 256) 1 else 2
        if (objects.size > 65535) throw Bad("对象太多")
        val out = ByteArrayOutputStream(256)
        out.write("bplist00".toByteArray(Charsets.US_ASCII))
        val offsets = IntArray(objects.size)
        for (i in objects.indices) {
            offsets[i] = out.size()
            write(out, objects[i], refs[i], refSize)
        }
        val table = out.size()
        val offSize = if (table < 256) 1 else if (table < 65536) 2 else 4
        for (o in offsets) put(out, o.toLong(), offSize)
        for (i in 0 until 6) out.write(0)
        out.write(offSize)
        out.write(refSize)
        put(out, objects.size.toLong(), 8)
        put(out, 0, 8)
        put(out, table.toLong(), 8)
        return out.toByteArray()
    }

    /** 把一棵值摊平成对象表，容器记下它引用的对象编号。返回这个值自己的编号。 */
    private fun flatten(v: Any?, objects: ArrayList<Any?>, refs: ArrayList<IntArray?>, depth: Int): Int {
        if (depth > MAX_DEPTH) throw Bad("嵌套太深")
        val index = objects.size
        objects.add(v)
        refs.add(null)
        if (v is List<*>) {
            val r = IntArray(v.size)
            for (i in v.indices) r[i] = flatten(v[i], objects, refs, depth + 1)
            refs[index] = r
        } else if (v is Map<*, *>) {
            val r = IntArray(v.size * 2)
            var i = 0
            for (k in v.keys) r[i++] = flatten(k as String, objects, refs, depth + 1)
            for (x in v.values) r[i++] = flatten(x, objects, refs, depth + 1)
            refs[index] = r
        }
        return index
    }

    private fun write(out: ByteArrayOutputStream, v: Any?, refs: IntArray?, refSize: Int) {
        when (v) {
            null -> out.write(0x00)
            false -> out.write(0x08)
            true -> out.write(0x09)
            is Int -> number(out, v.toLong())
            is Long -> number(out, v)
            is Float -> real(out, v.toDouble())
            is Double -> real(out, v)
            is ByteArray -> {
                size(out, 0x40, v.size)
                out.write(v)
            }
            is String -> {
                if (v.all { it.code < 128 }) {
                    size(out, 0x50, v.length)
                    out.write(v.toByteArray(Charsets.US_ASCII))
                } else {
                    size(out, 0x60, v.length)
                    out.write(v.toByteArray(Charsets.UTF_16BE))
                }
            }
            is List<*> -> {
                size(out, 0xA0, v.size)
                for (r in refs!!) put(out, r.toLong(), refSize)
            }
            is Map<*, *> -> {
                size(out, 0xD0, v.size)
                for (r in refs!!) put(out, r.toLong(), refSize)
            }
            else -> throw Bad("写不了这种类型：${v.javaClass.name}")
        }
    }

    private fun number(out: ByteArrayOutputStream, v: Long) {
        val n = if (v < 0) 3 else if (v < 256) 0 else if (v < 65536) 1 else if (v < 4294967296L) 2 else 3
        out.write(0x10 or n)
        put(out, v, 1 shl n)
    }

    private fun real(out: ByteArrayOutputStream, v: Double) {
        out.write(0x23)
        put(out, java.lang.Double.doubleToRawLongBits(v), 8)
    }

    private fun size(out: ByteArrayOutputStream, kind: Int, n: Int) {
        if (n < 15) {
            out.write(kind or n)
        } else {
            out.write(kind or 15)
            number(out, n.toLong())
        }
    }

    private fun put(out: ByteArrayOutputStream, v: Long, n: Int) {
        for (i in n - 1 downTo 0) out.write((v ushr (8 * i)).toInt())
    }
}
