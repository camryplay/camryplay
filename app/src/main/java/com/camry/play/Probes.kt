package com.camry.play

import com.camry.play.carplay.I2c
import com.camry.play.carplay.Mfi
import java.io.File

/** 调试页「车机状态」的一行：检查一项依赖是不是正常。 */
class Probe(val name: String, val check: () -> String) {
    /** 结果的第一个字符是状态：+ 正常、- 异常、? 还没有接上。后面是说明。 */
    @Volatile
    var result = "?未检测"
}

object Probes {
    private const val LATER = "?未接入"

    /** 车机自带的苹果鉴权芯片。整个 app 共用这一个。 */
    val chip = Mfi(I2c)

    val all = arrayOf(
        Probe("Root 通道") { if (service("pioneer.pfilesdoperator")) "+可用" else "-找不到原厂服务" },
        Probe("蓝牙") { if (service("jp.pioneer.ceam.Blueforce.manage")) "+服务在线" else "-找不到蓝牙服务" },
        Probe("热点") { LATER },
        Probe("DHCP") { LATER },
        Probe("鉴权") {
            val f = File(I2c.PATH)
            if (!f.exists()) "-找不到鉴权芯片节点"
            else if (!f.canRead() || !f.canWrite()) "-节点没有权限"   // 要等 root 通道放开
            else if (!I2c.open()) "-节点打不开"
            else if (!chip.probe()) "-芯片没有应答"
            else "+芯片在线，协议 ${chip.protocol}"
        },
        Probe("加解密") {
            // 一行放不下完整的原因：界面只显示冒号前面的，完整的进日志
            com.camry.play.carplay.Crypto.selfTest()?.let { Logs.warn("加解密自检：$it"); "-" + it.substringBefore('：') } ?: "+系统库可用"
        },
        Probe("车速") { Car.speedText() },
        Probe("昼夜") { Car.nightText() },
        Probe("仪表服务") { Car.meterState },
        Probe("方控") { Car.keyState },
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
