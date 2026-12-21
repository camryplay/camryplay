package com.camry.play

import android.os.Binder
import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** root 通道的请求格式：对着一个照车机上那个服务的读法写的假服务。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class RootTest {
    /** 和车机上的服务一样读：三个数，然后按字节数读命令（读的时候按 4 对齐往后跳）。 */
    private class Service : Binder() {
        val commands = ArrayList<String>()
        var codes = ArrayList<Int>()
        var answer: Int? = 0

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            codes.add(code)
            if (code != 14) return false
            data.readInt()                                  // 调用方的进程号
            val length = data.readInt()
            assertEquals("不要回数据", 0, data.readInt())
            val bytes = ByteArray((length + 3) / 4 * 4)
            for (i in bytes.indices step 4) {
                val word = data.readInt()
                for (k in 0 until 4) bytes[i + k] = (word shr 8 * k).toByte()
            }
            assertEquals("命令后面不能再有东西", 0, data.dataAvail())
            assertEquals("结尾要有一个 0", 0, bytes[length - 1].toInt())
            for (i in length until bytes.size) assertEquals("补的必须是 0", 0, bytes[i].toInt())
            commands.add(String(bytes, 0, length - 1))
            answer?.let { reply!!.writeInt(it) }
            return true
        }
    }

    @Test
    fun commandGoesOutAsTheServiceReadsIt() {
        val s = Service()
        // 各种长度：命令加结尾的 0 正好是 4 的倍数、差 1、差 2、差 3，还有中文
        for (cmd in listOf("abc", "true", "false", "chmod 660 /dev/i2c-1", "echo 中文", "")) {
            assertNull(cmd, Root.run(s, cmd))
            assertEquals(cmd, s.commands.last())
        }
        assertEquals(List(6) { 14 }, s.codes)

        // 命令退出码不是 0：服务回 -1
        s.answer = -1
        assertEquals("命令没有成功", Root.run(s, "false"))
        // 服务什么都没回
        s.answer = null
        assertEquals("原厂服务没有回结果", Root.run(s, "true"))
        // 服务不认这个调用号
        assertEquals("原厂服务不认这个调用", Root.run(object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int) = false
        }, "true"))
    }
}
