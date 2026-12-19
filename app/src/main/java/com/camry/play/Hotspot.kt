package com.camry.play

import java.security.SecureRandom

/** DHCP 发出的一条租约：手机拿到了哪个地址。 */
class Lease(val ip: String, val mac: String, val host: String)

/**
 * CarPlay 用的 Wi-Fi 热点：不走系统热点，自己起 hostapd 和自己的 DHCP。
 * 这里是不依赖车机的部分：地址规划、热点名和密码、hostapd 配置、DHCP 事件的解析。
 * 真正去起进程要走 root 通道，还没有接上。
 */
object Hotspot {
    /** 车机在热点上的地址。手机端网页的二维码按它生成，改了要重新生成。 */
    const val ADDRESS = "192.168.50.1"
    const val FIRST = "192.168.50.2"
    const val POOL = 8
    const val LEASE_SECONDS = 43200

    /** 热点是否已经起来。 */
    @Volatile
    var up = false

    /** 热点名。同一台车机一直是同一个，手机才会记住。 */
    fun ssid(): String = Prefs.text("ssid") { "Toyota-" + random(4, "0123456789ABCDEF") }

    /** 热点密码。第一次用时随机生成，之后不变；通过蓝牙发给手机，不用人输入。 */
    fun passphrase(): String = Prefs.text("passphrase") { random(16, "abcdefghjkmnpqrstuvwxyz23456789") }

    private fun random(n: Int, alphabet: String): String {
        val r = SecureRandom()
        val sb = StringBuilder(n)
        for (i in 0 until n) sb.append(alphabet[r.nextInt(alphabet.length)])
        return sb.toString()
    }

    /** 5 GHz 用 149 信道，2.4 GHz 用 6 信道。 */
    fun channel(band5: Boolean): Int = if (band5) 149 else 6

    /**
     * hostapd 的配置。[dir] 是 app 自己目录下放控制 socket 的地方。
     * WPA2-CCMP，最多两台设备。接口名和 802.11ac 能不能开要实机确认。
     */
    fun hostapdConf(iface: String, dir: String, ssid: String, passphrase: String, band5: Boolean): String {
        require(passphrase.length in 8..63 && ssid.isNotEmpty() && ssid.length <= 32)
        require((ssid + passphrase + iface + dir).none { it == '\n' || it == '\r' })
        val sb = StringBuilder(512)
        sb.append("interface=").append(iface).append('\n')
        sb.append("driver=nl80211\n")
        sb.append("ctrl_interface=").append(dir).append('\n')
        sb.append("ssid=").append(ssid).append('\n')
        sb.append("country_code=CN\nieee80211d=1\n")
        if (band5) {
            sb.append("hw_mode=a\nchannel=149\nieee80211n=1\nht_capab=[HT40+][SHORT-GI-20][SHORT-GI-40]\n")
        } else {
            sb.append("hw_mode=g\nchannel=6\nieee80211n=1\n")
        }
        sb.append("wmm_enabled=1\nauth_algs=1\nwpa=2\nwpa_key_mgmt=WPA-PSK\nrsn_pairwise=CCMP\n")
        sb.append("wpa_passphrase=").append(passphrase).append('\n')
        sb.append("ignore_broadcast_ssid=0\nap_isolate=0\nmax_num_sta=2\n")
        return sb.toString()
    }

    /** DHCP 程序发来的一行：「A 地址 MAC 主机名」。主机名可以为空或带空格。不认识的行返回 null。 */
    fun parseLease(line: String): Lease? {
        if (!line.startsWith("A ")) return null
        val a = line.indexOf(' ', 2)
        if (a < 0) return null
        val b = line.indexOf(' ', a + 1)
        val ip = line.substring(2, a)
        val mac = if (b < 0) line.substring(a + 1) else line.substring(a + 1, b)
        if (mac.length != 17 || ip.count { it == '.' } != 3) return null
        return Lease(ip, mac, if (b < 0) "" else line.substring(b + 1).trim())
    }
}

/**
 * 和 DHCP 程序之间的那条连接。socket 文件放在 app 自己的目录里。
 * DHCP 程序启动后先连上来，之后每发出一个地址就写一行；
 * 我们这头一关（或者 app 进程没了），它那头马上收到挂断，自己退出，所以不会留在外面。
 */
class DhcpLink(private val path: java.io.File, private val onLease: (Lease) -> Unit) {
    private var server: android.net.LocalServerSocket? = null
    private var holder: android.net.LocalSocket? = null

    @Volatile
    private var peer: android.net.LocalSocket? = null

    /** 开始等 DHCP 程序连上来。要在起 DHCP 程序之前调。 */
    fun open() {
        path.parentFile?.mkdirs()
        path.delete()   // 上次没删掉的
        val s = android.net.LocalSocket()
        s.bind(android.net.LocalSocketAddress(path.path, android.net.LocalSocketAddress.Namespace.FILESYSTEM))
        holder = s
        val srv = android.net.LocalServerSocket(s.fileDescriptor)
        server = srv
        Thread({ run(srv) }, "dhcp-link").apply { isDaemon = true }.start()
    }

    private fun run(srv: android.net.LocalServerSocket) {
        try {
            val c = srv.accept()
            peer = c
            Logs.core("DHCP 已就绪")
            val r = java.io.BufferedReader(java.io.InputStreamReader(c.inputStream), 256)
            while (true) {
                val line = r.readLine() ?: break
                val lease = Hotspot.parseLease(line) ?: continue
                Logs.core("手机已入网：${lease.ip} ${lease.host}")
                onLease(lease)
            }
        } catch (e: java.io.IOException) {
            // 我们自己关的，或者 DHCP 程序退出了
        }
        if (server != null) Logs.warn("DHCP 程序退出了")
    }

    /** 关掉连接：DHCP 程序随之退出。 */
    fun close() {
        val srv = server ?: return
        server = null
        try {
            peer?.close()
            srv.close()
            holder?.close()
        } catch (e: java.io.IOException) {
        }
        peer = null
        holder = null
        path.delete()
    }
}
