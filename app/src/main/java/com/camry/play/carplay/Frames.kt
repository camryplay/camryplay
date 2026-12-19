package com.camry.play.carplay

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * 加密的帧通道：控制连接、事件连接、iAP2 隧道都是这个格式。
 * 一帧是 2 字节明文长度（低位在前，也当附加数据）、密文、16 字节校验；
 * 两个方向各有一个从 0 数起的计数器当 nonce。一帧最多 0x4000 字节明文。
 * 读只能在一个线程上；写可以在任意线程上（加了锁）。缓冲区都是复用的。
 */
class Frames(shared: ByteArray, salt: String, readInfo: String, writeInfo: String?) {
    private var rd = Crypto.aeadNew(Crypto.hkdf(shared, salt, readInfo))
    private var wr = if (writeInfo == null) 0L else Crypto.aeadNew(Crypto.hkdf(shared, salt, writeInfo))
    private val rn = ByteArray(12)
    private val wn = ByteArray(12)
    private var rc = 0L
    private var wc = 0L
    private val wbuf = ByteArray(2 + MAX + Crypto.TAG)
    private val head = ByteArray(2)

    /** [read] 读到的明文在这里面，从 0 开始。 */
    val buf = ByteArray(MAX + Crypto.TAG)

    companion object {
        const val MAX = 0x4000

        fun counter(nonce: ByteArray, n: Long) {
            var v = n
            for (i in 4 until 12) {
                nonce[i] = v.toByte()
                v = v ushr 8
            }
        }

        fun readFully(input: InputStream, b: ByteArray, off: Int, len: Int): Boolean {
            var got = 0
            while (got < len) {
                val n = input.read(b, off + got, len - got)
                if (n < 0) return false
                got += n
            }
            return true
        }
    }

    /** 读一帧，返回明文长度；对方关了连接返回 -1；校验不过抛异常。 */
    fun read(input: InputStream): Int {
        if (!readFully(input, head, 0, 2)) return -1
        val n = (head[0].toInt() and 0xff) or (head[1].toInt() and 0xff shl 8)
        if (n > MAX) throw IOException("帧太长")
        if (!readFully(input, buf, 0, n + Crypto.TAG)) return -1
        counter(rn, rc++)
        if (Crypto.open(rd, rn, head, 0, 2, buf, 0, n + Crypto.TAG) != n) throw IOException("解密校验不过")
        return n
    }

    /** 把一段明文加密发出去，长的自动拆成几帧。 */
    @Synchronized
    fun write(out: OutputStream, data: ByteArray, off: Int, len: Int) {
        if (wr == 0L) throw IOException("通道已经关了")
        var p = off
        while (p < off + len) {
            val n = minOf(MAX, off + len - p)
            wbuf[0] = n.toByte()
            wbuf[1] = (n shr 8).toByte()
            System.arraycopy(data, p, wbuf, 2, n)
            counter(wn, wc++)
            if (Crypto.seal(wr, wn, wbuf, 0, 2, wbuf, 2, n) != n + Crypto.TAG) throw IOException("加密失败")
            out.write(wbuf, 0, 2 + n + Crypto.TAG)
            p += n
        }
        out.flush()
    }

    /** 写的一侧随时可以关。 */
    @Synchronized
    fun closeWrite() {
        if (wr != 0L) Crypto.aeadFree(wr)
        wr = 0
    }

    /** 读的一侧只能由读的那个线程自己关。 */
    fun closeRead() {
        if (rd != 0L) Crypto.aeadFree(rd)
        rd = 0
    }
}
