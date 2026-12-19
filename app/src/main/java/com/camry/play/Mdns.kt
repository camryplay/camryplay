package com.camry.play

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.camry.play.carplay.AirPlay
import com.camry.play.carplay.Identity
import com.camry.play.carplay.Info

/**
 * 用系统自带的服务发现（NSD）做两件事：广播我们的投屏服务；发现手机的控制端口后叫它来连。
 * 都是系统回调驱动的，我们自己没有线程在转。实机上还没有验证过（系统的 NSD 走不走热点那块网卡待确认）。
 */
object Mdns {
    fun start(context: Context, air: AirPlay, id: Identity, name: String) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val service = NsdServiceInfo()
        service.serviceName = name
        service.serviceType = "_airplay._tcp"
        service.port = air.port
        service.setAttribute("deviceid", id.deviceId)
        service.setAttribute("features", Info.featuresText())
        service.setAttribute("flags", "0x" + java.lang.Long.toHexString(Info.STATUS_FLAGS))
        service.setAttribute("model", "Camry")
        service.setAttribute("srcvers", Info.SOURCE_VERSION)
        service.setAttribute("protovers", "1.1")
        service.setAttribute("pi", id.pairingId)
        service.setAttribute("pk", id.publicHex)
        try {
            nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(s: NsdServiceInfo) = Logs.v { "mDNS 已广播 ${s.serviceName}" }
                override fun onRegistrationFailed(s: NsdServiceInfo, code: Int) = Logs.warn("mDNS 广播不出去，错误 $code")
                override fun onServiceUnregistered(s: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(s: NsdServiceInfo, code: Int) = Unit
            })
            nsd.discoverServices("_carplay-ctrl._tcp", NsdManager.PROTOCOL_DNS_SD, object : NsdManager.DiscoveryListener {
                override fun onServiceFound(s: NsdServiceInfo) {
                    nsd.resolveService(s, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(r: NsdServiceInfo) {
                            val host = r.host ?: return
                            // 请求会阻塞，不占系统的回调线程
                            Thread({ nudge(air, host, r.port) }, "nudge").start()
                        }

                        override fun onResolveFailed(r: NsdServiceInfo, code: Int) = Logs.v { "手机的控制端口解析不出来，错误 $code" }
                    })
                }

                override fun onServiceLost(s: NsdServiceInfo) = Unit
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, code: Int) = Logs.warn("mDNS 找不了手机，错误 $code")
                override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            })
        } catch (e: RuntimeException) {
            Logs.warn("系统的服务发现用不了：${e.message}")
        }
    }

    /** 连不上就隔 200 毫秒再试，最多 5 次；手机答了（不管答什么）就不再试。 */
    private fun nudge(air: AirPlay, host: java.net.InetAddress, port: Int) {
        for (i in 0 until 5) {
            if (air.nudge(host, port)) {
                Logs.v { "已叫手机来连（${host.hostAddress}:$port）" }
                return
            }
            Thread.sleep(200)
        }
        Logs.v { "叫不动手机（${host.hostAddress}:$port）" }
    }
}
