package com.camry.play

import java.io.File

/** 调试页「车机状态」的一行：检查一项依赖是不是正常。 */
class Probe(val name: String, val check: () -> String) {
    /** 结果的第一个字符是状态：+ 正常、- 异常、? 还没有接上。后面是说明。 */
    @Volatile
    var result = "?未检测"
}

object Probes {
    private const val LATER = "?未接入"

    val all = arrayOf(
        Probe("Root 通道") { if (service("pioneer.pfilesdoperator")) "+可用" else "-找不到原厂服务" },
        Probe("蓝牙") { if (service("jp.pioneer.ceam.Blueforce.manage")) "+服务在线" else "-找不到蓝牙服务" },
        Probe("热点") { LATER },
        Probe("DHCP") { LATER },
        Probe("鉴权") {
            val f = File("/dev/i2c-1")
            if (!f.exists()) "-找不到鉴权芯片节点" else if (f.canRead() && f.canWrite()) "+节点可读写" else "-节点没有权限"
        },
        Probe("车速") { LATER },
        Probe("昼夜") { LATER },
        Probe("仪表服务") { LATER },
        Probe("方控") { LATER },
    )

    /** 系统里有没有这个名字的 binder 服务。 */
    private fun service(name: String): Boolean = try {
        Class.forName("android.os.ServiceManager").getMethod("checkService", String::class.java).invoke(null, name) != null
    } catch (e: Throwable) {
        false
    }

    /** 全部重测一遍。在后台线程调用。 */
    fun run() {
        for (p in all) p.result = try {
            p.check()
        } catch (e: Throwable) {
            "-" + (e.message ?: e.javaClass.simpleName)
        }
    }
}
