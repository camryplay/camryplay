package com.camry.play.ui

/** 二维码一边有多少格。只用一种规格：版本 3、纠错 L，最多 53 字节，热点名加密码（45 字节）和下载地址都放得下。 */
internal const val QR_SIZE = 29
private const val DATA = 55     // 数据字节数
private const val ECC = 15      // 纠错字节数

/** 把 [text] 做成二维码，按 [行][列] 取，true 是黑格。 */
internal fun qr(text: String): Array<BooleanArray> {
    val n = QR_SIZE
    val dark = Array(n) { BooleanArray(n) }
    val used = Array(n) { BooleanArray(n) }
    fun set(r: Int, c: Int, on: Boolean) {
        if (r !in 0 until n || c !in 0 until n) return
        dark[r][c] = on
        used[r][c] = true
    }

    // 定位线，三个角上的大方块（带一圈白边），右下的小方块
    for (i in 0 until n) {
        set(6, i, i % 2 == 0)
        set(i, 6, i % 2 == 0)
    }
    for ((r, c) in arrayOf(3 to 3, 3 to n - 4, n - 4 to 3)) for (y in -4..4) for (x in -4..4) {
        val d = maxOf(Math.abs(x), Math.abs(y))
        set(r + y, c + x, d != 2 && d != 4)
    }
    for (y in -2..2) for (x in -2..2) set(22 + y, 22 + x, maxOf(Math.abs(x), Math.abs(y)) != 1)

    // 格式：纠错 L、掩码 0，算好的定值。两份
    for (i in 0 until 15) {
        val on = 0x77C4 shr i and 1 != 0
        if (i < 6) set(i, 8, on) else if (i < 8) set(i + 1, 8, on) else if (i == 8) set(8, 7, on) else set(8, 14 - i, on)
        if (i < 8) set(8, n - 1 - i, on) else set(n - 15 + i, 8, on)
    }
    set(n - 8, 8, true)

    // 从右下角起，两列一组上下来回填，跳过第 6 列；掩码 0：行加列是偶数的格子反色
    val bytes = codewords(text.toByteArray())
    var k = 0
    var right = n - 1
    var up = true
    while (right > 0) {
        if (right == 6) right--
        for (v in 0 until n) for (c in right downTo right - 1) {
            val r = if (up) n - 1 - v else v
            if (used[r][c]) continue
            val on = k < bytes.size * 8 && bytes[k shr 3] shr (7 - (k and 7)) and 1 != 0
            dark[r][c] = on != ((r + c) % 2 == 0)
            k++
        }
        right -= 2
        up = !up
    }
    return dark
}

/** 数据加纠错码。 */
private fun codewords(d: ByteArray): IntArray {
    require(d.size <= DATA - 2) { "二维码放不下 ${d.size} 字节" }
    // 开头是 4 位类型（0100，按字节）和 8 位长度，后面整体错开半个字节；空着的填 EC 11
    val out = IntArray(DATA + ECC)
    out[0] = 0x40 or (d.size shr 4)
    out[1] = d.size and 15 shl 4
    for (i in d.indices) {
        val b = d[i].toInt() and 255
        out[i + 1] = out[i + 1] or (b shr 4)
        out[i + 2] = b and 15 shl 4
    }
    for (i in d.size + 2 until DATA) out[i] = if ((i - d.size) % 2 == 0) 0xEC else 0x11

    // 里德-所罗门：先求生成多项式，再求余数
    val gen = IntArray(ECC)
    gen[ECC - 1] = 1
    var root = 1
    for (i in 0 until ECC) {
        for (j in 0 until ECC) gen[j] = times(gen[j], root) xor (if (j + 1 < ECC) gen[j + 1] else 0)
        root = times(root, 2)
    }
    val rem = IntArray(ECC)
    for (i in 0 until DATA) {
        val f = out[i] xor rem[0]
        for (j in 0 until ECC) rem[j] = (if (j + 1 < ECC) rem[j + 1] else 0) xor times(gen[j], f)
    }
    rem.copyInto(out, DATA)
    return out
}

/** GF(256) 里的乘法。 */
private fun times(a: Int, b: Int): Int {
    var z = 0
    for (i in 7 downTo 0) z = (z shl 1) xor ((z shr 7) * 0x11D) xor ((b shr i and 1) * a)
    return z
}
