package com.camry.play.carplay

/**
 * iAP2 控制消息的写法：40 40、总长、消息号，后面是一串参数；
 * 每个参数是长度、编号、内容。参数可以成组嵌套。数字都是高位在前。
 */
class Iap2Writer(capacity: Int = 512) {
    private var buf = ByteArray(capacity)
    private var len = 0
    private val open = IntArray(4)
    private var depth = 0

    fun begin(message: Int): Iap2Writer {
        len = 0
        depth = 0
        need(6)
        buf[0] = 0x40
        buf[1] = 0x40
        put16(4, message)
        len = 6
        return this
    }

    private fun need(n: Int) {
        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
    }

    private fun put16(at: Int, v: Int) {
        buf[at] = (v shr 8).toByte()
        buf[at + 1] = v.toByte()
    }

    private fun head(id: Int, size: Int) {
        need(4 + size)
        put16(len, 4 + size)
        put16(len + 2, id)
        len += 4
    }

    /** 没有内容的参数：出现就是「是」。 */
    fun flag(id: Int): Iap2Writer {
        head(id, 0)
        return this
    }

    fun u8(id: Int, v: Int): Iap2Writer {
        head(id, 1)
        buf[len++] = v.toByte()
        return this
    }

    fun u16(id: Int, v: Int): Iap2Writer {
        head(id, 2)
        put16(len, v)
        len += 2
        return this
    }

    fun u32(id: Int, v: Long): Iap2Writer {
        head(id, 4)
        put16(len, (v shr 16).toInt())
        put16(len + 2, v.toInt())
        len += 4
        return this
    }

    /** 文字：UTF-8，后面带一个 0。 */
    fun str(id: Int, s: String): Iap2Writer {
        val b = s.toByteArray(Charsets.UTF_8)
        head(id, b.size + 1)
        System.arraycopy(b, 0, buf, len, b.size)
        len += b.size
        buf[len++] = 0
        return this
    }

    fun blob(id: Int, b: ByteArray): Iap2Writer {
        head(id, b.size)
        System.arraycopy(b, 0, buf, len, b.size)
        len += b.size
        return this
    }

    /** 一串 16 位数（消息号清单）。 */
    fun u16s(id: Int, v: IntArray, count: Int): Iap2Writer {
        head(id, count * 2)
        for (i in 0 until count) {
            put16(len, v[i])
            len += 2
        }
        return this
    }

    /** 开一个组，之后写的参数都在组里，直到 [end]。 */
    fun group(id: Int): Iap2Writer {
        open[depth++] = len
        head(id, 0)
        return this
    }

    fun end(): Iap2Writer {
        val at = open[--depth]
        put16(at, len - at)
        return this
    }

    fun finish(): ByteArray {
        check(depth == 0 && len <= 0xffff)
        put16(2, len)
        return buf.copyOf(len)
    }
}

/**
 * 逐个读参数。读的是手机发来的内容，长度不对就当作读完了。
 * 用法：reset 之后 while (next()) 按 [id] 取值；组用 [enter] 交给另一个读取器。
 */
class Iap2Reader {
    private var buf = EMPTY
    private var pos = 0
    private var end = 0
    private var at = 0

    /** 当前参数的编号和内容长度。 */
    var id = 0
        private set
    var size = 0
        private set

    fun reset(b: ByteArray, off: Int, end: Int): Iap2Reader {
        buf = b
        pos = off
        this.end = end
        size = 0
        return this
    }

    fun next(): Boolean {
        if (end - pos < 4) return false
        val n = be(pos, 2).toInt()
        if (n < 4 || n > end - pos) {
            pos = end
            return false
        }
        id = be(pos + 2, 2).toInt()
        at = pos + 4
        size = n - 4
        pos += n
        return true
    }

    private fun be(p: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = v shl 8 or (buf[p + i].toLong() and 0xff)
        return v
    }

    /** 当前参数当作无符号数读，内容不够长返回 0。 */
    fun u8(): Int = if (size >= 1) be(at, 1).toInt() else 0
    fun u16(): Int = if (size >= 2) be(at, 2).toInt() else 0
    fun u32(): Long = if (size >= 4) be(at, 4) else 0

    /** 不管它占几个字节（最多 8 个），当作一个数读。 */
    fun uint(): Long = if (size in 1..8) be(at, size) else 0

    /** 当作一串 16 位数时的个数和第 i 个。 */
    val count16: Int get() = size / 2
    fun u16At(i: Int): Int = be(at + i * 2, 2).toInt()

    /** 文字读到第一个 0 为止。 */
    fun str(): String {
        var n = 0
        while (n < size && buf[at + n].toInt() != 0) n++
        return String(buf, at, n, Charsets.UTF_8)
    }

    fun blob(): ByteArray = buf.copyOfRange(at, at + size)

    /** 当前参数是一个组：让 [child] 去读它里面的参数。 */
    fun enter(child: Iap2Reader): Iap2Reader = child.reset(buf, at, at + size)

    private companion object {
        val EMPTY = ByteArray(0)
    }
}
