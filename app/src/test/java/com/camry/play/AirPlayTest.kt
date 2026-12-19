package com.camry.play

import com.camry.play.carplay.AirPlay
import com.camry.play.carplay.Crypto
import com.camry.play.carplay.Frames
import com.camry.play.carplay.Identity
import com.camry.play.carplay.Iap2Session
import com.camry.play.carplay.Info
import com.camry.play.carplay.PairStore
import com.camry.play.carplay.Pairing
import com.camry.play.carplay.Plist
import com.camry.play.carplay.Tlv8
import com.camry.play.carplay.TouchReport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 投屏控制面：配对的数学对着另一份独立实现算出的值核对；
 * 整个会话在本机回环地址上跑一遍，手机那一头在测试里另写。
 */
class AirPlayTest {
    private fun hex(s: String): ByteArray {
        val t = s.filter { !it.isWhitespace() }
        return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun native() {
        val jni = System.getProperty("camry.jni")
        assumeTrue(jni != null && File(jni).exists() && Crypto.load(jni, "/usr/lib/libboringssl.dylib") == null)
    }

    private val ref: Map<String, String> by lazy {
        javaClass.getResourceAsStream("/pairing.txt")!!.bufferedReader().readLines().associate { it.substringBefore(' ') to it.substringAfter(' ') }
    }

    private class Store : PairStore {
        val keys = HashMap<String, ByteArray>()
        override fun key(phoneId: String) = keys[phoneId]
        override fun remember(phoneId: String, key: ByteArray) { keys[phoneId] = key }
    }

    private fun identity() = Identity.create(hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"), "0f1e2d3c-acc")!!

    private fun tlv(vararg items: Pair<Int, ByteArray>) = Tlv8.encode(*items)
    private fun state(n: Int) = 6 to byteArrayOf(n.toByte())

    @Test
    fun identitySurvivesSaveAndLoad() {
        native()
        val id = identity()
        assertEquals("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", id.publicHex)
        assertTrue(Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}").matches(id.deviceId))
        assertEquals(2, id.deviceId.substring(0, 2).toInt(16) and 3)          // 本地管理的单播地址
        val back = Identity.load(id.save())!!
        assertArrayEquals(id.publicKey, back.publicKey)
        assertArrayEquals(id.privateKey, back.privateKey)
        assertEquals(id.pairingId, back.pairingId)
        assertEquals(id.deviceId, back.deviceId)
        assertNull(Identity.load("zz 1"))
        assertNull(Identity.load("abcd"))
    }

    @Test
    fun pairSetupMatchesIndependentReference() {
        native()
        val id = identity()
        val store = Store()
        // 随机数固定成和参照实现一样的：盐 0..15，私钥 100..131
        val fixed = ArrayDeque(listOf(ByteArray(16) { it.toByte() }, ByteArray(32) { (100 + it).toByte() }))
        val p = Pairing(id, store) { fixed.removeFirst().also { b -> assertEquals(it, b.size) } }

        val m2 = Tlv8.decode(p.setup(tlv(state(1), 0 to byteArrayOf(0))))
        assertArrayEquals(byteArrayOf(2), m2[6])
        assertEquals(ref["B"], m2[3]!!.hex())
        assertEquals(384, m2[3]!!.size)
        assertArrayEquals(ByteArray(16) { it.toByte() }, m2[2])

        // 证明不对：报错，不给出我们的证明
        val wrong = Tlv8.decode(p.setup(tlv(state(3), 3 to hex(ref["A"]!!), 4 to ByteArray(64))))
        assertArrayEquals(byteArrayOf(4), wrong[6]); assertArrayEquals(byteArrayOf(2), wrong[7]); assertNull(wrong[4])

        val m4 = Tlv8.decode(p.setup(tlv(state(3), 3 to hex(ref["A"]!!), 4 to hex(ref["M1"]!!))))
        assertNull(m4[7])
        assertEquals(ref["M2"], m4[4]!!.hex())

        // 手机交出长期公钥：记下来
        val m6 = Tlv8.decode(p.setup(tlv(state(5), 5 to hex(ref["M5"]!!))))
        assertNull(m6[7])
        assertEquals(ref["phonePub"], store.keys["PHONE-0001"]!!.hex())
        // 我们交出去的：配对号、公钥、签名
        val inner = Tlv8.decode(Crypto.openOnce(hex(ref["SK"]!!), Crypto.label("PS-Msg06"), m6[5]!!)!!)
        assertEquals(id.pairingId, String(inner[1]!!))
        assertArrayEquals(id.publicKey, inner[3])
        assertTrue(Crypto.edVerify(hex(ref["accSignKey"]!!) + inner[1]!! + inner[3]!!, inner[10]!!, id.publicKey))

        // 乱序、被改过的内容：报错，不记东西
        val q = Pairing(id, Store()) { ByteArray(it) { 1 } }
        assertNotNull(Tlv8.decode(q.setup(tlv(state(3), 3 to ByteArray(384), 4 to ByteArray(64))))[7])
        assertNotNull(Tlv8.decode(q.setup(tlv(state(5), 5 to ByteArray(40))))[7])
        assertNotNull(Tlv8.decode(q.setup(byteArrayOf(1, 9, 0)))[7])
        q.setup(tlv(state(1)))
        assertNotNull(Tlv8.decode(q.setup(tlv(state(3), 3 to ByteArray(384), 4 to ByteArray(64))))[7])   // A 是 0
    }

    @Test
    fun outboxKeepsOrderAndNeverBlocks() {
        val box = com.camry.play.carplay.Outbox(4)
        val got = ByteArray(12)
        val a = byteArrayOf(1); val b = byteArrayOf(2)
        fun report(n: Int) = ByteArray(12) { n.toByte() }
        assertTrue(box.command(a))
        box.touch(report(7))
        assertTrue(box.command(b))
        box.touch(report(8))
        // 满了：最新那一格是触摸，用新的盖掉；命令放不进去
        box.touch(report(9))
        assertFalse(box.command(byteArrayOf(3)))
        assertTrue(box.take(got) === a)
        assertTrue(box.take(got) === com.camry.play.carplay.Outbox.TOUCH); assertEquals(7, got[0].toInt())
        assertTrue(box.take(got) === b)
        assertTrue(box.take(got) === com.camry.play.carplay.Outbox.TOUCH); assertEquals(9, got[0].toInt())
        // 满了而最新那一格是命令：这一份触摸丢掉，命令都还在
        for (i in 0 until 4) assertTrue(box.command(byteArrayOf(i.toByte())))
        box.touch(report(5))
        for (i in 0 until 4) assertEquals(i, box.take(got)!![0].toInt())
        // 空了以后等着；关掉就返回 null
        val waiter = Thread { assertNull(box.take(ByteArray(12))) }
        waiter.start()
        box.close()
        waiter.join(5000)
        assertFalse(waiter.isAlive)
        assertTrue(box.command(a)); assertNull(box.take(got))
    }

    @Test
    fun parameterSetsFromDecoderRecord() {
        fun sets(s: String) = hex(s).let { com.camry.play.carplay.parameterSets(it, 0, it.size) }
        assertEquals("000000016764001f" + "0000000168ee", sets("01 64 00 1F FF E1 00 04 67 64 00 1F 01 00 02 68 EE")!!.hex())
        // 两个 SPS、两个 PPS
        assertEquals("0000000167" + "000000016701" + "0000000168" + "000000016802", sets("01 64 00 1F FF E2 00 01 67 00 02 67 01 02 00 01 68 00 02 68 02")!!.hex())
        for (bad in arrayOf("", "00 64 00 1F FF E1 00 04 67 64 00 1F 01 00 02 68 EE", "01 64 00 1F FF E1 00 09 67 64", "01 64 00 1F FF E1 00 01 67", "01 64 00 1F FF E0 01 00 01 68", "01 64 00 1F FF E1 00 01 67 01 00 05 68")) {
            assertNull(bad, sets(bad))
        }
    }

    @Test
    fun nudgeAsksThePhoneToConnect() {
        native()
        val air = AirPlay(Info.Config("Toyota", "Camry", "Toyota", "AA:BB:CC:DD:EE:FF", 1280, 720, 300, 60, null, "Toyota"), identity(), Store(), Car(), { ByteArray(it) }, Car())
        for (status in arrayOf("HTTP/1.1 200 OK", "HTTP/1.1 204 No Content", "HTTP/1.1 503 Busy", "")) {
            val phone = java.net.ServerSocket(0, 1, local)
            val seen = LinkedBlockingQueue<String>()
            val t = Thread {
                phone.accept().use { c ->
                    val buf = ByteArray(1024); var n = 0
                    while (!String(buf, 0, n).endsWith("\r\n\r\n")) n += c.getInputStream().read(buf, n, buf.size - n)
                    seen.add(String(buf, 0, n))
                    if (status.isNotEmpty()) c.getOutputStream().write((status + "\r\n\r\n").toByteArray())
                }
            }
            t.start()
            assertEquals(status, status.startsWith("HTTP/1.1 2"), air.nudge(local, phone.localPort))
            assertEquals(
                "GET /ctrl-int/1/connect HTTP/1.1\r\nHost: 127.0.0.1:${phone.localPort}\r\nUser-Agent: AirPlay/950.7.1\r\n" +
                    "AirPlay-Receiver-Device-ID: ${identity().deviceId.replace(":", "")}\r\nConnection: close\r\n\r\n",
                seen.poll(5, TimeUnit.SECONDS),
            )
            t.join(5000); phone.close()
        }
        // 手机那头没有人在听
        val dead = java.net.ServerSocket(0, 1, local); val port = dead.localPort; dead.close()
        assertFalse(air.nudge(local, port, 500))
    }

    // ---------------------------------------------------------------- 整个会话

    private class Car : AirPlay.Host, Iap2Session.Auth {
        val events = LinkedBlockingQueue<String>()
        val logs = LinkedBlockingQueue<String>()
        var digest: ByteArray? = null
        val cert = ByteArray(600) { (it * 5).toByte() }
        override val protocol = 3
        override fun certificate() = cert
        override fun sign(challenge: ByteArray): ByteArray { digest = challenge; return ByteArray(64) { (challenge[it % challenge.size] + 1).toByte() } }
        override fun log(msg: String) { logs.add(msg) }
        override fun onSession(phone: String) { events.add("session $phone") }
        override fun onRecord() { events.add("record") }
        override fun onCommand(type: String, params: Map<*, *>?) { events.add("command $type $params") }
        override fun onTunnel(buf: ByteArray, off: Int, len: Int) { events.add("tunnel " + buf.copyOfRange(off, off + len).joinToString("") { "%02x".format(it) }) }
        override fun onTunnelOpen() { events.add("tunnel open") }
        override fun onVideoConfig(sets: ByteArray) { events.add("config " + sets.joinToString("") { "%02x".format(it) }) }
        override fun onVideoFrame(buf: ByteArray, off: Int, len: Int, key: Boolean) {
            events.add("frame " + buf.copyOfRange(off, off + len).joinToString("") { "%02x".format(it) } + if (key) " key" else "")
        }
        override fun onSessionEnd(reason: String) { events.add("end $reason") }
        fun next(): String = events.poll(5, TimeUnit.SECONDS) ?: "（5 秒内什么都没有）"
    }

    /** 一条请求—应答的连接，握手以后换成加密的。 */
    private class Wire(val socket: Socket) {
        var frames: Frames? = null
        private val input: InputStream = socket.getInputStream()
        private val pending = ByteArrayOutputStream()

        fun send(text: String, body: ByteArray = ByteArray(0)) {
            val all = (text + "\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray() + body
            val f = frames
            if (f == null) socket.getOutputStream().write(all) else f.write(socket.getOutputStream(), all, 0, all.size)
        }

        /** 读一条完整的消息：头和内容。连接断了返回 null。 */
        fun read(): Pair<String, ByteArray>? {
            while (true) {
                val b = pending.toByteArray()
                val s = String(b, Charsets.ISO_8859_1)
                val end = s.indexOf("\r\n\r\n")
                if (end >= 0) {
                    val n = Regex("(?i)content-length: (\\d+)").find(s.substring(0, end))?.groupValues?.get(1)?.toInt() ?: 0
                    if (b.size >= end + 4 + n) {
                        pending.reset()
                        pending.write(b, end + 4 + n, b.size - end - 4 - n)
                        return s.substring(0, end) to b.copyOfRange(end + 4, end + 4 + n)
                    }
                }
                val f = frames
                if (f == null) {
                    val chunk = ByteArray(2048)
                    val n = try { input.read(chunk) } catch (e: java.io.IOException) { -1 }
                    if (n < 0) return null
                    pending.write(chunk, 0, n)
                } else {
                    val n = try { f.read(input) } catch (e: java.io.IOException) { -1 }
                    if (n < 0) return null
                    pending.write(f.buf, 0, n)
                }
            }
        }

        fun ask(text: String, body: ByteArray = ByteArray(0)): Pair<String, ByteArray> {
            send(text, body)
            return read() ?: error("连接断了")
        }
    }

    private val local = InetAddress.getByName("127.0.0.1")
    private fun plist(v: Any?) = Plist.encode(v)

    @Test
    fun wholeSessionOverLoopback() {
        native()
        val id = identity()
        val store = Store()
        val car = Car()
        val cfg = Info.Config("Toyota", "Camry", "Toyota", "AA:BB:CC:DD:EE:FF", 1280, 720, 200, 30, ByteArray(10) { 9 }, "Toyota")
        var seed = 0
        val air = AirPlay(cfg, id, store, car, { n -> ByteArray(n) { (it * 7 + ++seed).toByte() } }, car)
        val port = air.start(0, local)
        try {
            // 手机的长期密钥，车机已经认识
            val phonePub = ByteArray(32); val phonePriv = ByteArray(64)
            assertTrue(Crypto.edKeypair(ByteArray(32) { (it + 32).toByte() }, phonePub, phonePriv))
            store.remember("PHONE-0001", phonePub)
            val phoneId = "PHONE-0001".toByteArray()

            val c = Wire(Socket(local, port))
            // ---- 握手
            val eph = ByteArray(32) { (it + 3).toByte() }
            val ephPub = Crypto.x25519Public(eph)
            val r1 = c.ask("POST /pair-verify RTSP/1.0\r\nCSeq: 1\r\nContent-Type: application/pairing+tlv8", tlv(state(1), 3 to ephPub))
            assertTrue(r1.first.startsWith("RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Type: application/pairing+tlv8"))
            val m2 = Tlv8.decode(r1.second)
            val carEph = m2[3]!!
            val shared = ByteArray(32)
            assertTrue(Crypto.x25519(shared, eph, carEph))
            val vk = Crypto.hkdf(shared, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
            val inner = Tlv8.decode(Crypto.openOnce(vk, Crypto.label("PV-Msg02"), m2[5]!!)!!)
            assertEquals(id.pairingId, String(inner[1]!!))
            assertTrue(Crypto.edVerify(carEph + inner[1]!! + ephPub, inner[10]!!, id.publicKey))
            val sig = ByteArray(64)
            assertTrue(Crypto.edSign(ephPub + phoneId + carEph, phonePriv, sig))
            val m4 = Tlv8.decode(c.ask("POST /pair-verify RTSP/1.0\r\nCSeq: 2", tlv(state(3), 5 to Crypto.sealOnce(vk, Crypto.label("PV-Msg03"), tlv(1 to phoneId, 10 to sig))!!)).second)
            assertArrayEquals(byteArrayOf(4), m4[6]); assertNull(m4[7])
            assertEquals("session 127.0.0.1", car.next())
            // 从这里起两个方向都加密；密钥的名字是从手机这头看的
            c.frames = Frames(shared, "Control-Salt", "Control-Read-Encryption-Key", "Control-Write-Encryption-Key")

            // ---- 苹果鉴权
            val aPriv = ByteArray(32) { (it + 90).toByte() }
            val aPub = Crypto.x25519Public(aPriv)
            val a = c.ask("POST /auth-setup RTSP/1.0\r\nCSeq: 3", byteArrayOf(1) + aPub).second
            val carPub = a.copyOfRange(0, 32)
            assertEquals(600, java.nio.ByteBuffer.wrap(a, 32, 4).int)
            assertArrayEquals(car.cert, a.copyOfRange(36, 636))
            assertEquals(64, java.nio.ByteBuffer.wrap(a, 636, 4).int)
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(carPub + aPub), car.digest)
            val secret = ByteArray(32)
            Crypto.x25519(secret, aPriv, carPub)
            val sha = MessageDigest.getInstance("SHA-1")
            val aes = Cipher.getInstance("AES/CTR/NoPadding")
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(sha.digest("AES-KEY".toByteArray() + secret).copyOf(16), "AES"), IvParameterSpec(sha.digest("AES-IV".toByteArray() + secret).copyOf(16)))
            assertArrayEquals(car.sign(car.digest!!), aes.doFinal(a.copyOfRange(640, 704)))
            assertTrue(c.ask("POST /auth-setup RTSP/1.0\r\nCSeq: 4", ByteArray(5)).first.startsWith("RTSP/1.0 400"))

            // ---- 设备信息
            val infoReply = c.ask("GET /info RTSP/1.0\r\nCSeq: 5")
            assertTrue(infoReply.first.contains("Content-Type: application/x-apple-binary-plist"))
            val info = Plist.decode(infoReply.second) as Map<*, *>
            assertEquals("Toyota", info["name"]); assertEquals("Camry", info["model"]); assertEquals("Toyota", info["manufacturer"])
            assertEquals(id.deviceId, info["deviceID"])
            assertEquals(0x615203A4E2L, info["features"])                 // 去掉音频那几位以后的值
            assertEquals("0x5203a4e2,0x61", Info.featuresText())
            assertEquals("Toyota", info["oemIconLabel"]); assertEquals(true, info["oemIconVisible"])
            assertNull(info["audioFormats"])
            val display = (info["displays"] as List<*>)[0] as Map<*, *>
            assertEquals(1280L, display["widthPixels"]); assertEquals(720L, display["heightPixels"])
            assertEquals(200L, display["widthPhysical"]); assertEquals(113L, display["heightPhysical"]); assertEquals(30L, display["maxFPS"])
            val modes = info["modes"] as Map<*, *>
            assertEquals(-1L, ((modes["appStates"] as List<*>)[1] as Map<*, *>)["speechMode"])
            val hids = info["hidDevices"] as List<*>
            assertEquals(listOf("2a2a2a2a", "2a2a2a2c"), hids.map { (it as Map<*, *>)["uuid"] })
            // 触摸屏的定义：逐字节核对
            assertEquals(
                hex(
                    """05 0D 09 04 A1 01
                    05 0D 09 22 A1 02 09 38 75 08 95 01 81 02 15 00 25 01 09 33 75 01 95 01 81 02 95 07 81 03
                    05 01 26 00 05 09 30 75 10 95 01 81 02 26 D0 02 09 31 81 02 C0
                    05 0D 09 22 A1 02 09 38 75 08 95 01 81 02 15 00 25 01 09 33 75 01 95 01 81 02 95 07 81 03
                    05 01 26 00 05 09 30 75 10 95 01 81 02 26 D0 02 09 31 81 02 C0
                    C0""",
                ).hex(),
                ((hids[0] as Map<*, *>)["hidDescriptor"] as ByteArray).hex(),
            )
            assertEquals(
                hex("05 0C 09 01 A1 01 15 00 25 06 05 0C 0A 00 00 0A B0 00 0A B1 00 0A CD 00 0A B5 00 0A B6 00 0A 9E 02 75 08 95 01 81 00 C0").hex(),
                ((hids[1] as Map<*, *>)["hidDescriptor"] as ByteArray).hex(),
            )

            // ---- 建会话：事件通道、对时、保活
            val s1 = Plist.decode(c.ask("SETUP rtsp://x RTSP/1.0\r\nCSeq: 6", plist(mapOf("name" to "Wei 的 iPhone", "model" to "iPhone16,1", "osVersion" to "19.2", "timingPort" to 5, "keepAliveLowPower" to true))).second) as Map<*, *>
            assertEquals(listOf("iAPChannel", "viewAreas"), s1["enabledFeatures"])
            assertTrue((s1["keepAlivePort"] as Long) > 0)
            assertEquals("手机：Wei 的 iPhone iPhone16,1 iOS 19.2", car.logs.poll(5, TimeUnit.SECONDS))

            val e = Wire(Socket(local, (s1["eventPort"] as Long).toInt()))
            e.frames = Frames(shared, "Events-Salt", "Events-Write-Encryption-Key", "Events-Read-Encryption-Key")
            fun command(): Pair<String, Map<*, *>> { val m = e.read()!!; return m.first to (Plist.decode(m.second) as Map<*, *>) }
            // 一连上就先收到昼夜
            val first = command()
            assertTrue(first.first.startsWith("POST /command RTSP/1.0\r\nContent-Type: application/x-apple-binary-plist"))
            assertTrue(first.first.endsWith("CSeq: 1"))
            assertEquals(mapOf("type" to "setNightMode", "params" to mapOf("nightMode" to false)), first.second)
            air.nightMode(true)
            assertEquals(mapOf("type" to "setNightMode", "params" to mapOf("nightMode" to true)), command().second)

            // 触摸：一个手指按在 (640, 360)
            val touch = TouchReport()
            assertTrue(touch.set(7, true, 640, 360))
            air.touch(touch.bytes); touch.sent()
            val t1 = command()
            assertTrue(t1.first.endsWith("CSeq: 3"))
            assertEquals("hidSendReport", t1.second["type"]); assertEquals("2a2a2a2a", t1.second["uuid"]); assertNull(t1.second["params"])
            assertEquals("000180026801010000000000", (t1.second["hidReport"] as ByteArray).hex())
            // 第二个手指按下，第一个抬起（带着最后的位置报一次），之后它的位置清空；第三个手指不管
            assertTrue(touch.set(9, true, 100, 700)); assertFalse(touch.set(11, true, 1, 1))
            assertTrue(touch.set(7, false, 650, 300))
            air.touch(touch.bytes); touch.sent()
            assertEquals("00008a022c010101" + "6400bc02", (command().second["hidReport"] as ByteArray).hex())
            assertEquals("000000000000" + "01016400bc02", touch.bytes.hex())
            assertTrue(touch.set(11, true, 5, 6))                         // 空出来的位置可以给新的手指
            assertEquals("000105000600", touch.bytes.copyOf(6).hex())
            // 三指手势开始：按着的手指全部抬起，带着最后的坐标；再调一次就没有可抬的了
            assertTrue(touch.releaseAll())
            assertEquals("000005000600" + "01006400bc02", touch.bytes.hex())
            assertFalse(touch.releaseAll())
            touch.sent()
            assertEquals("000000000000" + "010000000000", touch.bytes.hex())
            assertTrue(touch.set(11, true, 5, 6))
            // 序号变成两位数以后消息照样对
            for (i in 0 until 8) { air.touch(touch.bytes); command() }
            air.touch(touch.bytes)
            assertTrue(command().first.endsWith("CSeq: 13"))

            // 方控下一首：按下再松开
            air.mediaKey(Info.KEY_NEXT)
            assertEquals("04", (command().second["hidReport"] as ByteArray).hex())
            val up = command().second
            assertEquals("2a2a2a2c", up["uuid"]); assertEquals("00", (up["hidReport"] as ByteArray).hex())

            // 手机在事件通道上发请求：回 200
            e.send("POST /hello RTSP/1.0\r\nCSeq: 44")
            assertEquals("RTSP/1.0 200 OK\r\nCSeq: 44\r\nContent-Length: 0", e.read()!!.first)

            // 对时：手机的发送时间抄到应答的第一个时间里
            DatagramSocket().use { u ->
                u.soTimeout = 5000
                val q = ByteArray(32); q[0] = 0x80.toByte(); q[1] = 0xD2.toByte(); q[3] = 7
                for (i in 0 until 8) q[24 + i] = (i + 1).toByte()
                u.send(DatagramPacket(q, 32, local, (s1["timingPort"] as Long).toInt()))
                val back = DatagramPacket(ByteArray(64), 64)
                u.receive(back)
                assertEquals(32, back.length)
                assertEquals(0xD3.toByte(), back.data[1])
                assertEquals("0102030405060708", back.data.copyOfRange(8, 16).hex())
                val seconds = java.nio.ByteBuffer.wrap(back.data, 16, 4).int.toLong() and 0xffffffffL
                assertTrue(Math.abs(seconds - (System.currentTimeMillis() / 1000 + 2208988800L)) < 5)
            }

            // ---- 建流：画面和 iAP2 隧道接，音频不接
            val s2 = Plist.decode(
                c.ask(
                    "SETUP rtsp://x RTSP/1.0\r\nCSeq: 7",
                    plist(mapOf("streams" to listOf(
                        mapOf("type" to 110, "streamConnectionID" to -5L),
                        mapOf("type" to 130, "clientTypeUUID" to "e9459fd0-bcad-4c45-820f-1e72447ef2f2", "seed" to 12345L, "streamConnectionID" to 77L),
                        mapOf("type" to 100, "audioType" to "default", "streamConnectionID" to 3L),
                    ))),
                ).second,
            ) as Map<*, *>
            val streams = s2["streams"] as List<*>
            assertEquals(listOf(110L, 130L), streams.map { (it as Map<*, *>)["type"] })
            assertEquals(1L, (streams[1] as Map<*, *>)["streamID"]); assertEquals(77L, (streams[1] as Map<*, *>)["streamConnectionID"])
            assertEquals("没有接的流：类型 100 default", car.logs.poll(5, TimeUnit.SECONDS))

            // 画面流。连接号是负数时按无符号数写进密钥的盐里
            val screen = Socket(local, ((streams[0] as Map<*, *>)["dataPort"] as Long).toInt())
            val key = Crypto.aeadNew(Crypto.hkdf(shared, "DataStream-Salt18446744073709551611", "DataStream-Output-Encryption-Key"))
            fun message(opcode: Int, body: ByteArray, counter: Long = -1): ByteArray {
                val encrypted = counter >= 0
                val size = body.size + if (encrypted) 16 else 0
                val head = ByteArray(128)
                head[0] = size.toByte(); head[1] = (size shr 8).toByte(); head[4] = opcode.toByte()
                for (i in 0 until 8) head[8 + i] = (0x11 * (i + 1)).toByte()
                head[100] = 0x42
                if (!encrypted) return head + body
                val nonce = ByteArray(12); Frames.counter(nonce, counter)
                val buf = body.copyOf(size)
                assertEquals(size, Crypto.seal(key, nonce, head, 0, 128, buf, 0, body.size))
                return head + buf
            }
            val avcc = hex("01 64 00 1F FF E1 00 04 67 64 00 1F 01 00 02 68 EE")
            screen.getOutputStream().write(message(1, hex("00 00 00 19 61 76 63 43") .copyOf(4) + "avcC".toByteArray() + avcc))
            assertEquals("config 000000016764001f" + "0000000168ee", car.next())
            // 一帧里两个 NAL：长度前缀原地换成起始码
            screen.getOutputStream().write(message(0, hex("00 00 00 02 65 88  00 00 00 03 41 9A 01"), 0))
            assertEquals("frame 000000016588" + "00000001419a01 key", car.next())
            // 心跳不算帧：下一帧的计数接着是 1
            screen.getOutputStream().write(message(2, ByteArray(0)))
            screen.getOutputStream().write(message(0, hex("00 00 00 01 09"), 1))
            assertEquals("frame 0000000109", car.next())

            // iAP2 隧道：加密帧里一个个带 32 字节头的包，只有 comm 的内容是 iAP2 字节；包可以跨帧
            val tunnel = Socket(local, ((streams[1] as Map<*, *>)["dataPort"] as Long).toInt())
            assertEquals("tunnel open", car.next())
            val tf = Frames(shared, "DataStream-Salt12345", "DataStream-Input-Encryption-Key", "DataStream-Output-Encryption-Key")
            fun pack(command: String, body: ByteArray): ByteArray {
                val b = ByteArray(32 + body.size)
                java.nio.ByteBuffer.wrap(b).putInt(b.size)
                "data".toByteArray().copyInto(b, 4); command.toByteArray().copyInto(b, 16)
                body.copyInto(b, 32)
                return b
            }
            val two = pack("sync", ByteArray(4)) + pack("comm", hex("FF 55 02 00 EE 10")) + pack("comm", hex("FF 5A 00 09"))
            tf.write(tunnel.getOutputStream(), two, 0, 50)
            tf.write(tunnel.getOutputStream(), two, 50, two.size - 50)
            assertEquals("tunnel ff550200ee10", car.next())
            assertEquals("tunnel ff5a0009", car.next())
            // 车机 → 手机这个方向走事件通道
            air.tunnelWrite(hex("FF 5A 00 1D 80 63 00"), 5)
            val iap = command().second
            assertEquals("iAPSendMessage", iap["type"]); assertEquals("ff5a001d80", ((iap["params"] as Map<*, *>)["data"] as ByteArray).hex())
            air.forceKeyFrame()
            assertEquals(mapOf("type" to "forceKeyFrame"), command().second)

            // ---- 开始；手机发命令；别的请求一律回 200
            assertTrue(c.ask("RECORD rtsp://x RTSP/1.0\r\nCSeq: 8").first.startsWith("RTSP/1.0 200 OK\r\nCSeq: 8"))
            assertEquals("record", car.next())
            c.ask("POST /command RTSP/1.0\r\nCSeq: 9", plist(mapOf("type" to "requestUI")))
            assertEquals("command requestUI null", car.next())
            c.ask("POST /command RTSP/1.0\r\nCSeq: 10", plist(mapOf("type" to "duckAudio", "params" to mapOf("durationMs" to 500))))
            assertEquals("command duckAudio {durationMs=500}", car.next())
            assertTrue(c.ask("POST /feedback RTSP/1.0\r\nCSeq: 11").first.startsWith("RTSP/1.0 200 OK"))
            assertTrue(c.ask("GET_PARAMETER rtsp://x RTSP/1.0\r\nCSeq: 12").first.startsWith("RTSP/1.0 200 OK"))
            // 两条请求挤在一起发
            c.send("OPTIONS * RTSP/1.0\r\nCSeq: 13"); c.send("OPTIONS * RTSP/1.0\r\nCSeq: 14")
            assertTrue(c.read()!!.first.contains("CSeq: 13")); assertTrue(c.read()!!.first.contains("CSeq: 14"))

            // ---- 手机断开：会话结束，各条流的连接都被关掉；监听还在
            c.socket.close()
            assertEquals("end 手机断开了连接", car.next())
            assertEquals(-1, screen.getInputStream().read())
            assertNull(e.read())
            Crypto.aeadFree(key)

            // ---- 不认识的手机：握手报错；没过握手就要建流：断开
            val d = Wire(Socket(local, port))
            val dm2 = Tlv8.decode(d.ask("POST /pair-verify RTSP/1.0\r\nCSeq: 1", tlv(state(1), 3 to ephPub)).second)
            val dShared = ByteArray(32); Crypto.x25519(dShared, eph, dm2[3]!!)
            val dvk = Crypto.hkdf(dShared, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
            val stranger = Tlv8.decode(d.ask("POST /pair-verify RTSP/1.0\r\nCSeq: 2", tlv(state(3), 5 to Crypto.sealOnce(dvk, Crypto.label("PV-Msg03"), tlv(1 to "NOBODY".toByteArray(), 10 to sig))!!)).second)
            assertArrayEquals(byteArrayOf(2), stranger[7])
            // 认识的手机但签名不对
            d.ask("POST /pair-verify RTSP/1.0\r\nCSeq: 3", tlv(state(1), 3 to ephPub))
            val forged = Tlv8.decode(d.ask("POST /pair-verify RTSP/1.0\r\nCSeq: 4", tlv(state(3), 5 to ByteArray(90))).second)
            assertArrayEquals(byteArrayOf(2), forged[7])
            d.send("SETUP rtsp://x RTSP/1.0\r\nCSeq: 5", plist(mapOf("timingPort" to 1)))
            assertNull(d.read())
            assertTrue(car.events.isEmpty())
        } finally {
            air.stop()
        }
    }
}
