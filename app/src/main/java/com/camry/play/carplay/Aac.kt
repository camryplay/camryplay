package com.camry.play.carplay

import java.io.File

/**
 * AAC 解码，用车机自带的飞思卡尔解码库，安装包里不带。只解 AAC-LC 的裸帧（手机的音乐就是这种）。
 * 在收包的线程上一包调一次，不经过系统的编解码服务、不跨进程，不分配内存。
 * 用系统的解码器时，放音乐光解码这一截就占 14% 一个核，这个库自己只要 1.3%（2026-12-29 台架实测）。
 */
object Aac {
    /** 一包解出来最多这么多字节：1024 个采样、两个声道、16 位。 */
    const val FRAME_BYTES = 4096

    /** 加载的结果：null 是可用，否则是不可用的原因。用不了就退回系统的解码器。 */
    @Volatile
    var problem: String? = "还没有加载"
        private set

    val ready: Boolean get() = problem == null

    /**
     * 加载。和 [Opus] 一样：系统不让应用直接打开这两个库，给了 [dir]（应用自己的目录）时复制进去再开，
     * 先开核心、再开依赖它的那一层；复制品随应用卸载消失。会读写文件，不要在主线程调。[jni] 只在电脑上测试时给。
     */
    fun load(dir: File?, jni: String? = null, lib: String = "/system/lib/lib_aacd_wrap_arm12_elinux_android.so"): String? {
        if (problem == null) return null
        problem = try {
            if (jni == null) System.loadLibrary("camry") else System.load(jni)
            var path = lib
            if (dir != null) {
                System.load(Crypto.mirror(File(File(lib).parentFile, "lib_aac_dec_v2_arm12_elinux.so"), dir).path)
                path = Crypto.mirror(File(lib), dir).path
            }
            val r = open0(path)
            when {
                r == null -> null
                r.startsWith("!") -> "打不开：" + r.substring(1)
                else -> "缺 $r"
            }
        } catch (e: Throwable) {
            // 文件不在（别的固件）、复制不了、转接层加载不了，都算用不了
            e.message ?: e.javaClass.simpleName
        }
        return problem
    }

    @JvmStatic
    private external fun open0(lib: String): String?

    /** [rate] Hz、[channels] 个声道的解码器。返回 0 是建不起来。用完要 [decoderFree]。 */
    @JvmStatic
    external fun decoderNew(rate: Int, channels: Int): Long

    @JvmStatic
    external fun decoderFree(dec: Long)

    /**
     * 把 data[off, off+len) 这一帧解到 [out] 开头：16 位、低位在前、左右交替。
     * 返回字节数；0 是这一帧没有声音（每一路的第一帧）；负数是解不了。
     */
    @JvmStatic
    external fun decode(dec: Long, data: ByteArray, off: Int, len: Int, out: ByteArray): Int
}
