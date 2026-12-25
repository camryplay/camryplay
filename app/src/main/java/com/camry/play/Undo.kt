package com.camry.play

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.IOException

/**
 * 记下「改过、还没改回去」的系统状态，保证最后能改回去。
 *
 * 用法：动手改之前先 [note]（落了盘才返回），改回去之后 [done]。正常退出时照 [pending] 一项项还原；
 * app 被杀、崩了来不及还原的，下次启动时 [pending] 里还有，先把它们还原了再做别的。
 *
 * 存的只是「哪一项」和一个数。还原用的命令是这里写死的，只把那个数按格式填进去，不从文件里读命令。
 * 在后台线程上用（会写盘）。
 */
@SuppressLint("ApplySharedPref")   // 记录必须先落盘，才能去改
class Undo(private val store: SharedPreferences, private val boot: String) {
    /** 一项还原。[command] 是要用 root 跑的命令。 */
    class Step(val what: String, val command: String)

    /** 记一笔。[value] 的含义看是哪一项：[I2C] 是节点原来的权限。写盘失败返回 false，这时不要去改。 */
    fun note(what: String, value: Int): Boolean = store.edit().putInt(what, value).putString(what + BOOT, boot).commit()

    /** 记着的那个数，没记是 -1。 */
    fun noted(what: String): Int = store.getInt(what, -1)

    fun done(what: String) {
        store.edit().remove(what).remove(what + BOOT).commit()
    }

    /** 还没还原的，按该做的顺序。 */
    fun pending(): List<Step> {
        val out = ArrayList<Step>(1)
        // 设备节点每次开机都是新建的：不是这次开机改的就不用管了，把记录擦掉
        if (store.contains(I2C)) {
            val mode = store.getInt(I2C, -1)
            if (store.getString(I2C + BOOT, null) != boot || mode !in 0..511) done(I2C)
            else out.add(Step(I2C, "chmod " + Integer.toOctalString(mode) + " /dev/i2c-1"))
        }
        return out
    }

    companion object {
        /** 鉴权芯片的设备节点：用之前放开了权限。 */
        const val I2C = "i2c"
        /**
         * 蓝牙里某台手机「要用哪些服务」的设定：连串口前给它加了串口那一位。记的是「手机号 × 256 + 原来的设定」。
         * 这一项存在车机的蓝牙数据库里，重启也还在，所以不看是不是这次开机改的；还原由 [Bluetooth] 自己发，不走 root 命令。
         */
        const val PROFILES = "profiles"
        /** 投屏时断开了这台手机的蓝牙电话，还没连回去。记的是手机号；由 [Bluetooth] 自己连，不走 root 命令。 */
        const val PARTED = "parted"
        /** 投屏时改了仪表服务的内存，还没改回去。由 [Meter] 自己还原：[pending] 别处也在用，投屏中途会误伤。 */
        const val METER = "meter"
        /** 投屏时拦了车机地图发往仪表的导航（改的是原厂地图服务的内存），还没改回去。也由 [Meter] 自己还原。 */
        const val NAVI = "navi"
        private const val BOOT = "_boot"
        private var shared: Undo? = null

        /** 整个 app 共用的那一本。 */
        @Synchronized
        fun of(context: Context): Undo =
            shared ?: Undo(context.getSharedPreferences("undo", Context.MODE_PRIVATE), bootId()).also { shared = it }

        /** 这一次开机的编号。读不到就都当成同一次：最多是重启后多改一次本来就对的权限。 */
        private fun bootId(): String = try {
            File("/proc/sys/kernel/random/boot_id").readText().trim()
        } catch (e: IOException) {
            ""
        }
    }
}
