package com.camry.play.carplay

import java.io.File

/**
 * Opus 编解码，用车机系统自带的 libopus，安装包里不带。
 * 编码和解码都是一次调用处理一个 20 毫秒的包，不分配内存。
 */
object Opus {
    /** 加载的结果：null 是可用，否则是不可用的原因。 */
    @Volatile
    var problem: String? = "还没有加载"
        private set

    val ready: Boolean get() = problem == null

    /**
     * 加载。系统不让应用直接打开这个库时，把它复制到应用自己的目录 [dir] 里再打开（复制品随应用卸载消失）。
     * 会读写文件，不要在主线程调。[jni]、[lib] 只在电脑上测试时给。
     */
    fun load(dir: File?, jni: String? = null, lib: String = "/system/lib/libopus.so"): String? {
        if (problem == null) return null
        problem = try {
            if (jni == null) System.loadLibrary("camry") else System.load(jni)
            var missing = open0(lib)
            if (missing == "libopus" && dir != null) {
                val src = File(lib)
                val copy = File(dir, "libopus.so")
                if (src.exists()) {
                    if (!copy.exists() || copy.length() != src.length()) src.copyTo(copy, true)
                    missing = open0(copy.path)
                }
            }
            if (missing == "libopus") "系统里的 libopus 打不开" else missing?.let { "系统的 libopus 缺 $it" }
        } catch (e: Throwable) {
            "转接层加载不了：${e.message}"
        }
        return problem
    }

    @JvmStatic
    private external fun open0(lib: String): String?

    /** 单声道、语音用途的编码器。[rate] 是输入的采样率，[bitrate] 是每秒的位数。返回 0 是失败。用完要 [encoderFree]。 */
    @JvmStatic
    external fun encoderNew(rate: Int, bitrate: Int): Long

    @JvmStatic
    external fun encoderFree(enc: Long)

    /** 把 pcm 里前 [samples] 个采样编成一个包，写到 out[off, off+max)。返回包的长度，失败返回负数。 */
    @JvmStatic
    external fun encode(enc: Long, pcm: ShortArray, samples: Int, out: ByteArray, off: Int, max: Int): Int

    /** 单声道的解码器，[rate] 是输出的采样率。返回 0 是失败。用完要 [decoderFree]。 */
    @JvmStatic
    external fun decoderNew(rate: Int): Long

    @JvmStatic
    external fun decoderFree(dec: Long)

    /** 把 data[off, off+len) 这一个包解到 [pcm] 里。返回采样数，失败返回负数。 */
    @JvmStatic
    external fun decode(dec: Long, data: ByteArray, off: Int, len: Int, pcm: ShortArray): Int
}
