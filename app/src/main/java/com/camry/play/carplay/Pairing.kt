package com.camry.play.carplay

import java.math.BigInteger
import java.security.MessageDigest

/** 车机这一头的长期身份：一对签名密钥和一个配对号。第一次用时生成，之后不变，手机靠它认出这台车机。 */
class Identity(val publicKey: ByteArray, val privateKey: ByteArray, val pairingId: String) {
    /** 写成 MAC 样子的设备号：由公钥算出来，所以也不变。设备信息、iAP2 里报的都是它。 */
    val deviceId: String

    /** 公钥的十六进制写法（小写）。 */
    val publicHex: String = hex(publicKey)

    init {
        val h = MessageDigest.getInstance("SHA-256").digest(publicKey)
        h[0] = ((h[0].toInt() and 0xfc) or 0x02).toByte()      // 本地管理的单播地址
        val sb = StringBuilder(17)
        for (i in 0 until 6) {
            if (i > 0) sb.append(':')
            sb.append(HEX[h[i].toInt() shr 4 and 15]).append(HEX[h[i].toInt() and 15])
        }
        deviceId = sb.toString().uppercase()
    }

    /** 存成一行文字。 */
    fun save(): String = hex(privateKey) + " " + pairingId

    companion object {
        private const val HEX = "0123456789abcdef"

        fun hex(b: ByteArray): String {
            val sb = StringBuilder(b.size * 2)
            for (x in b) sb.append(HEX[x.toInt() shr 4 and 15]).append(HEX[x.toInt() and 15])
            return sb.toString()
        }

        fun unhex(s: String): ByteArray? {
            if (s.length % 2 != 0) return null
            val out = ByteArray(s.length / 2)
            for (i in out.indices) {
                val a = Character.digit(s[i * 2], 16)
                val b = Character.digit(s[i * 2 + 1], 16)
                if (a < 0 || b < 0) return null
                out[i] = (a shl 4 or b).toByte()
            }
            return out
        }

        /** 新生成一个身份。[seed] 是 32 个随机字节，[pairingId] 是随便一个不会重复的字符串。 */
        fun create(seed: ByteArray, pairingId: String): Identity? {
            val pub = ByteArray(32)
            val priv = ByteArray(64)
            return if (Crypto.edKeypair(seed, pub, priv)) Identity(pub, priv, pairingId) else null
        }

        fun load(text: String): Identity? {
            val at = text.indexOf(' ')
            val priv = (if (at < 0) null else unhex(text.substring(0, at))) ?: return null
            if (priv.size != 64) return null
            return Identity(priv.copyOfRange(32, 64), priv, text.substring(at + 1))
        }
    }
}

/** 配对过的手机：手机的配对号 → 它的长期公钥。 */
interface PairStore {
    fun key(phoneId: String): ByteArray?
    fun remember(phoneId: String, key: ByteArray)
}

/**
 * 投屏连接开头的两段握手，内容都是 TLV8。
 * 第一次见的手机先走 [setup]（固定口令的 SRP，互相交出长期公钥并记下来）；
 * 每次连接都走 [verify]（临时密钥交换，再用长期密钥互相签名），得到这次连接的共享密钥 [shared]。
 * [random] 给出指定个数的随机字节。[ready] 给出提前算好的那一份，没有就现算。
 */
class Pairing(
    private val id: Identity, private val store: PairStore, private val ready: () -> Srp? = { null },
    private val random: (Int) -> ByteArray,
) {
    /** 这次连接的共享密钥；verify 走完才有。后面所有通道的密钥都从它派生。 */
    var shared: ByteArray? = null
        private set

    private var srp: Srp? = null
    private var sessionKey: ByteArray? = null

    private var ourEph: ByteArray? = null
    private var phoneEph: ByteArray? = null
    private var verifyKey: ByteArray? = null
    private var pending: ByteArray? = null

    private companion object {
        const val IDENTIFIER = 1
        const val SALT = 2
        const val PUBLIC = 3
        const val PROOF = 4
        const val ENCRYPTED = 5
        const val STATE = 6
        const val ERROR = 7
        const val SIGNATURE = 10

        fun state(n: Int) = STATE to byteArrayOf(n.toByte())
        fun error(n: Int) = Tlv8.encode(state(n), ERROR to byteArrayOf(2))
    }

    fun setup(body: ByteArray): ByteArray {
        val t = try {
            Tlv8.decode(body)
        } catch (e: IllegalArgumentException) {
            return error(2)
        }
        when (t[STATE]?.firstOrNull()?.toInt()) {
            1 -> {
                val s = ready() ?: Srp(random(16), random(32))
                srp = s
                return Tlv8.encode(state(2), PUBLIC to s.publicKey, SALT to s.salt)
            }
            3 -> {
                val s = srp ?: return error(4)
                val proof = s.verify(t[PUBLIC] ?: return error(4), t[PROOF] ?: return error(4)) ?: return error(4)
                sessionKey = s.key
                return Tlv8.encode(state(4), PROOF to proof)
            }
            5 -> {
                val k = sessionKey ?: return error(6)
                val sk = Crypto.hkdf(k, "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info")
                val plain = Crypto.openOnce(sk, Crypto.label("PS-Msg05"), t[ENCRYPTED] ?: return error(6)) ?: return error(6)
                val inner = try {
                    Tlv8.decode(plain)
                } catch (e: IllegalArgumentException) {
                    return error(6)
                }
                val phoneId = inner[IDENTIFIER] ?: return error(6)
                val phoneKey = inner[PUBLIC] ?: return error(6)
                val sig = inner[SIGNATURE] ?: return error(6)
                if (phoneKey.size != 32 || sig.size != 64) return error(6)
                val signed = Crypto.hkdf(k, "Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info") + phoneId + phoneKey
                if (!Crypto.edVerify(signed, sig, phoneKey)) return error(6)
                store.remember(String(phoneId, Charsets.UTF_8), phoneKey)

                val ourId = id.pairingId.toByteArray(Charsets.UTF_8)
                val ours = ByteArray(64)
                val mine = Crypto.hkdf(k, "Pair-Setup-Accessory-Sign-Salt", "Pair-Setup-Accessory-Sign-Info") + ourId + id.publicKey
                if (!Crypto.edSign(mine, id.privateKey, ours)) return error(6)
                val sealed = Crypto.sealOnce(sk, Crypto.label("PS-Msg06"), Tlv8.encode(IDENTIFIER to ourId, PUBLIC to id.publicKey, SIGNATURE to ours))
                    ?: return error(6)
                srp = null
                sessionKey = null
                return Tlv8.encode(state(6), ENCRYPTED to sealed)
            }
        }
        return error(2)
    }

    fun verify(body: ByteArray): ByteArray {
        val t = try {
            Tlv8.decode(body)
        } catch (e: IllegalArgumentException) {
            return error(2)
        }
        when (t[STATE]?.firstOrNull()?.toInt()) {
            1 -> {
                val theirs = t[PUBLIC] ?: return error(2)
                if (theirs.size != 32) return error(2)
                val priv = random(32)
                val pub = Crypto.x25519Public(priv)
                val secret = ByteArray(32)
                if (!Crypto.x25519(secret, priv, theirs)) return error(2)
                val vk = Crypto.hkdf(secret, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
                val ourId = id.pairingId.toByteArray(Charsets.UTF_8)
                val sig = ByteArray(64)
                if (!Crypto.edSign(pub + ourId + theirs, id.privateKey, sig)) return error(2)
                val sealed = Crypto.sealOnce(vk, Crypto.label("PV-Msg02"), Tlv8.encode(IDENTIFIER to ourId, SIGNATURE to sig)) ?: return error(2)
                ourEph = pub
                phoneEph = theirs
                verifyKey = vk
                pending = secret
                shared = null
                return Tlv8.encode(state(2), PUBLIC to pub, ENCRYPTED to sealed)
            }
            3 -> {
                val vk = verifyKey ?: return error(4)
                val plain = Crypto.openOnce(vk, Crypto.label("PV-Msg03"), t[ENCRYPTED] ?: return error(4)) ?: return error(4)
                val inner = try {
                    Tlv8.decode(plain)
                } catch (e: IllegalArgumentException) {
                    return error(4)
                }
                val phoneId = inner[IDENTIFIER] ?: return error(4)
                val sig = inner[SIGNATURE] ?: return error(4)
                // 不认识这台手机（配对记录丢了）：报错，手机会回头重新配对
                val key = store.key(String(phoneId, Charsets.UTF_8)) ?: return error(4)
                if (sig.size != 64 || !Crypto.edVerify(phoneEph!! + phoneId + ourEph!!, sig, key)) return error(4)
                shared = pending
                verifyKey = null
                pending = null
                return Tlv8.encode(state(4))
            }
        }
        return error(2)
    }
}

/** SRP-6a 的服务端：3072 位的群、SHA-512、固定的用户名和口令（不用人输入）。 */
class Srp(val salt: ByteArray, secret: ByteArray) {
    val publicKey: ByteArray
    var key: ByteArray? = null
        private set

    private val b = BigInteger(1, secret)
    private val v: BigInteger
    private val bPub: BigInteger

    init {
        val x = BigInteger(1, h(salt, h("Pair-Setup:3939".toByteArray(Charsets.US_ASCII))))
        v = G.modPow(x, N)
        val k = BigInteger(1, h(N_BYTES, pad(G)))
        bPub = k.multiply(v).add(G.modPow(b, N)).mod(N)
        publicKey = pad(bPub)
    }

    /** 核对手机的证明。对了返回我们的证明，并算出会话密钥 [key]；不对返回 null。 */
    fun verify(aBytes: ByteArray, proof: ByteArray): ByteArray? {
        val a = BigInteger(1, aBytes)
        if (a.mod(N).signum() == 0) return null
        val pa = pad(a)
        val u = BigInteger(1, h(pa, publicKey))
        val s = a.multiply(v.modPow(u, N)).mod(N).modPow(b, N)
        val k = h(minimal(s))
        val hn = h(N_BYTES)
        val hg = h(byteArrayOf(5))
        for (i in hn.indices) hn[i] = (hn[i].toInt() xor hg[i].toInt()).toByte()
        val expected = h(hn, h("Pair-Setup".toByteArray(Charsets.US_ASCII)), salt, pa, publicKey, k)
        if (!MessageDigest.isEqual(expected, proof)) return null
        key = k
        return h(pa, proof, k)
    }

    private companion object {
        val N = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
            "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
            "15728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7" +
            "ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C" +
            "BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
            16,
        )
        val G: BigInteger = BigInteger.valueOf(5)
        val N_BYTES = minimal(N)

        fun h(vararg parts: ByteArray): ByteArray {
            val d = MessageDigest.getInstance("SHA-512")
            for (p in parts) d.update(p)
            return d.digest()
        }

        /** 不带前导 0 的大端字节。 */
        fun minimal(x: BigInteger): ByteArray {
            val b = x.toByteArray()
            return if (b.size > 1 && b[0].toInt() == 0) b.copyOfRange(1, b.size) else b
        }

        /** 左边补 0 到 384 字节。 */
        fun pad(x: BigInteger): ByteArray {
            val m = minimal(x)
            val out = ByteArray(384)
            System.arraycopy(m, 0, out, 384 - m.size, m.size)
            return out
        }
    }
}
