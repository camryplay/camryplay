package com.camry.play

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.Socket

/** 手机端网页：在本机回环地址上起服务，用真的 socket 去请求。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class ShareTest {
    private val local = InetAddress.getByName("127.0.0.1")

    @Before
    fun start() {
        Share.start(RuntimeEnvironment.getApplication(), local, 0)
        assertTrue(Share.running)
    }

    @After
    fun stop() = Share.stop()

    private fun request(text: String): String = Socket(local, Share.port).use { s ->
        s.soTimeout = 5000
        s.getOutputStream().write(text.toByteArray())
        try {
            s.getInputStream().readBytes().toString(Charsets.UTF_8)
        } catch (e: java.net.SocketException) {
            ""   // 服务端没读完就关了连接：也算拒绝
        }
    }

    private fun get(path: String) = request("GET $path HTTP/1.1\r\nHost: x\r\nUser-Agent: test\r\n\r\n")

    @Test
    fun servesPageStatusAndLogs() {
        Logs.core("测试用的一行核心日志")
        Logs.verbose = true
        Logs.v { "测试用的一行详细日志" }
        Logs.verbose = false
        val page = get("/")
        assertTrue(page.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue(page.contains("text/html") && page.contains("<title>CamryPlay</title>"))
        val status = get("/status")
        assertTrue(status.contains("\"state\":\"未连接\"") && status.contains("\"version\":\"${BuildConfig.VERSION_NAME}\""))
        val core = get("/log?core")
        assertTrue(core.contains("filename=\"camryplay-core.txt\""))
        assertTrue(core.contains("测试用的一行核心日志") && !core.contains("测试用的一行详细日志"))
        val fresh = get("/log?core&t=1766700000000")                 // 网页下载时带着防缓存的时间
        assertTrue(fresh.contains("filename=\"camryplay-core.txt\"") && !fresh.contains("测试用的一行详细日志"))
        val all = get("/log?t=1766700000000")
        assertTrue(all.contains("测试用的一行核心日志") && all.contains("测试用的一行详细日志"))
    }

    @Test
    fun refusesEverythingElse() {
        assertTrue(get("/shot").startsWith("HTTP/1.1 503 "))          // 截图要等 root 通道
        assertTrue(get("/etc/passwd").startsWith("HTTP/1.1 404 "))
        assertTrue(get("/../share.html").startsWith("HTTP/1.1 404 "))
        assertEquals("", request("POST / HTTP/1.1\r\n\r\n"))            // 只收 GET
        assertEquals("", request("GET /" + "a".repeat(5000) + " HTTP/1.1\r\n\r\n"))
        // 坏请求之后服务还活着
        assertTrue(get("/").startsWith("HTTP/1.1 200 OK"))
    }
}
