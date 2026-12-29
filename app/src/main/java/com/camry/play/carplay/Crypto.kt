package com.camry.play.carplay

import java.io.File
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 投屏要用的加解密。算法都是系统 libcrypto 的，这里只是转接：
 * ChaCha20-Poly1305（每帧视频、每包音频、控制消息）、X25519、Ed25519。
 * HKDF 用系统的 HMAC 拼，只在建连接时算几次。
 */
object Crypto {
    const val TAG = 16

    /** 系统库加载的结果：null 是可用，否则是原因。 */
    @Volatile
    var problem: String? = "还没有加载"
        private set

    val ready: Boolean get() = problem == null

    /**
     * 加载转接层和系统库。这台车机的系统不让应用直接打开系统库（放行了也会弹一句警告），
     * 所以给了 [dir]（应用自己的目录）时，先把库复制进去再打开；复制品随应用卸载消失。
     * 会读写文件，不要在主线程调。[jni]、[lib] 只在电脑上测试时给。
     */
    @Synchronized
    fun load(dir: File? = null, jni: String? = null, lib: String = "/system/lib/libcrypto.so"): String? {
        if (problem == null) return null
        problem = try {
            if (jni == null) System.loadLibrary("camry") else System.load(jni)
            open0(if (dir != null) mirror(File(lib), dir).path else lib)?.let { "系统加密库缺 $it" }
        } catch (e: Throwable) {
            "转接层加载不了：${e.message}"
        }
        return problem
    }

    /** 把系统库复制到自己的目录里；大小一样就当已经复制过。 */
    internal fun mirror(src: File, dir: File): File {
        val copy = File(dir, src.name)
        if (!copy.exists() || copy.length() != src.length()) src.copyTo(copy, true)
        return copy
    }

    @JvmStatic
    private external fun open0(lib: String): String?

    /** 建一个 ChaCha20-Poly1305 上下文，密钥 32 字节。返回 0 是失败。用完要 [aeadFree]。 */
    @JvmStatic
    external fun aeadNew(key: ByteArray): Long

    @JvmStatic
    external fun aeadFree(ctx: Long)

    /**
     * 原地加密 buf[off, off+len)，后面再写 16 字节校验（所以 buf 在 off+len 之后要留 16 字节）。
     * nonce 是 12 字节；附加数据最多 160 字节。返回密文加校验的长度，失败返回 -1。
     */
    @JvmStatic
    external fun seal(ctx: Long, nonce: ByteArray, ad: ByteArray?, adOff: Int, adLen: Int, buf: ByteArray, off: Int, len: Int): Int

    /** 原地解密 buf[off, off+len)，len 含 16 字节校验。返回明文长度；校验不过返回 -1，内容不变。 */
    @JvmStatic
    external fun open(ctx: Long, nonce: ByteArray, ad: ByteArray?, adOff: Int, adLen: Int, buf: ByteArray, off: Int, len: Int): Int

    /** 同 [open]，在直接缓冲区上做（解码器的输入缓冲区）。off 从缓冲区开头算，不看 position。 */
    @JvmStatic
    external fun openDirect(ctx: Long, nonce: ByteArray, ad: ByteArray?, adOff: Int, adLen: Int, buf: ByteBuffer, off: Int, len: Int): Int

    // 画面流的收包，都用 [dupFd] 复制出来的描述符。关连接的一方要先 shutdownInput，[recvFully] 才醒得过来

    /** 复制一个描述符，失败返回 -1。用完要 [closeFd]。 */
    @JvmStatic
    external fun dupFd(fd: java.io.FileDescriptor): Int

    @JvmStatic
    external fun closeFd(fd: Int)

    /** 以后 [seconds] 秒一个字节都没来就算超时。 */
    @JvmStatic
    external fun recvLimit(fd: Int, seconds: Int)

    /** 收满 [len] 字节放到直接缓冲区的 [off] 处。返回 1 是收满了，0 是连接关了，-1 是超时，-2 是出错。 */
    @JvmStatic
    external fun recvFully(fd: Int, buf: ByteBuffer, off: Int, len: Int): Int

    /** 把直接缓冲区开头 [n] 字节里每个 NAL 前面的 4 字节长度改成起始码。返回 1 是里面有关键帧，0 是没有，-1 是长度对不上。 */
    @JvmStatic
    external fun startCodes(buf: ByteBuffer, n: Int): Int

    /** 一次性的加密：建上下文、加密、释放。只用在配对这种一次连接算几回的地方。 */
    fun sealOnce(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray? {
        val ctx = aeadNew(key)
        if (ctx == 0L) return null
        val buf = plain.copyOf(plain.size + TAG)
        val n = seal(ctx, nonce, null, 0, 0, buf, 0, plain.size)
        aeadFree(ctx)
        return if (n == buf.size) buf else null
    }

    fun openOnce(key: ByteArray, nonce: ByteArray, sealed: ByteArray): ByteArray? {
        val ctx = aeadNew(key)
        if (ctx == 0L) return null
        val buf = sealed.clone()
        val n = open(ctx, nonce, null, 0, 0, buf, 0, buf.size)
        aeadFree(ctx)
        return if (n >= 0) buf.copyOf(n) else null
    }

    /** 12 字节的 nonce：前 4 字节 0，后 8 字节是一个 ASCII 标签。 */
    fun label(text: String): ByteArray = ByteArray(4) + text.toByteArray(Charsets.US_ASCII)

    /** out = X25519(私钥, 对方公钥)，三个都是 32 字节。 */
    @JvmStatic
    external fun x25519(out: ByteArray, priv: ByteArray, peer: ByteArray): Boolean

    /** 由私钥算公钥。 */
    fun x25519Public(priv: ByteArray): ByteArray {
        val base = ByteArray(32)
        base[0] = 9
        val out = ByteArray(32)
        check(x25519(out, priv, base)) { "X25519 失败" }
        return out
    }

    /** 由 32 字节种子生成 Ed25519 密钥：公钥 32 字节，私钥 64 字节。 */
    @JvmStatic
    external fun edKeypair(seed: ByteArray, pub: ByteArray, priv: ByteArray): Boolean

    @JvmStatic
    external fun edSign(msg: ByteArray, priv: ByteArray, sig: ByteArray): Boolean

    @JvmStatic
    external fun edVerify(msg: ByteArray, sig: ByteArray, pub: ByteArray): Boolean

    /** HKDF-SHA512（RFC 5869）。 */
    fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(64) else salt, "HmacSHA512"))
        val prk = mac.doFinal(secret)
        mac.init(SecretKeySpec(prk, "HmacSHA512"))
        val out = ByteArray(length)
        var block = ByteArray(0)
        var done = 0
        var i = 1
        while (done < length) {
            mac.update(block)
            mac.update(info)
            mac.update(i++.toByte())
            block = mac.doFinal()
            val n = minOf(block.size, length - done)
            System.arraycopy(block, 0, out, done, n)
            done += n
        }
        return out
    }

    fun hkdf(secret: ByteArray, salt: String, info: String, length: Int = 32): ByteArray =
        hkdf(secret, salt.toByteArray(Charsets.US_ASCII), info.toByteArray(Charsets.US_ASCII), length)

    /**
     * 自检：拿公开标准里的测试数据过一遍系统库，确认它的算法就是我们要的那一版。
     * 返回 null 是通过，否则是哪一项不对。调试页「车机状态」用。
     */
    fun selfTest(): String? {
        load()?.let { return it }
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val nonce = byteArrayOf(7, 0, 0, 0, 0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47)
        val ad = byteArrayOf(0x50, 0x51, 0x52, 0x53, 0xc0.toByte(), 0xc1.toByte(), 0xc2.toByte(), 0xc3.toByte(), 0xc4.toByte(), 0xc5.toByte(), 0xc6.toByte(), 0xc7.toByte())
        val text = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
        val buf = text.toByteArray(Charsets.US_ASCII).copyOf(text.length + TAG)
        val ctx = aeadNew(key)
        if (ctx == 0L) return "ChaCha20-Poly1305 建不起来"
        try {
            if (seal(ctx, nonce, ad, 0, ad.size, buf, 0, text.length) != buf.size) return "ChaCha20-Poly1305 加密失败"
            // RFC 7539 2.8.2 的校验值开头
            if (buf[text.length] != 0x1a.toByte() || buf[text.length + 1] != 0xe1.toByte() || buf[buf.size - 1] != 0x91.toByte()) {
                return "ChaCha20-Poly1305 不是 RFC 7539 那一版"
            }
            if (open(ctx, nonce, ad, 0, ad.size, buf, 0, buf.size) != text.length) return "ChaCha20-Poly1305 解密失败"
        } finally {
            aeadFree(ctx)
        }
        val seed = ByteArray(32) { it.toByte() }
        val pub = ByteArray(32)
        val priv = ByteArray(64)
        val sig = ByteArray(64)
        if (!edKeypair(seed, pub, priv) || !edSign(key, priv, sig) || !edVerify(key, sig, pub)) return "Ed25519 不对"
        val a = x25519Public(seed)
        val b = x25519Public(key)
        val s1 = ByteArray(32)
        val s2 = ByteArray(32)
        if (!x25519(s1, seed, b) || !x25519(s2, key, a) || !s1.contentEquals(s2)) return "X25519 不对"
        return null
    }
}
