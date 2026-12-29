package com.camry.play

import com.camry.play.carplay.Crypto
import java.io.File
import java.net.Socket

/** 电脑上的转接层和加密库；没有就返回 false。 */
object HostNative {
    fun load(): Boolean {
        // 电脑上的 Java 把描述符藏在套接字的实现里
        com.camry.play.carplay.descriptor = { s ->
            var impl: Any = Socket::class.java.getDeclaredMethod("getImpl").apply { isAccessible = true }.invoke(s)
            if (impl.javaClass.simpleName == "SocksSocketImpl") {
                impl = impl.javaClass.superclass.getDeclaredField("delegate").apply { isAccessible = true }.get(impl)
            }
            java.net.SocketImpl::class.java.getDeclaredField("fd").apply { isAccessible = true }.get(impl) as java.io.FileDescriptor
        }
        val jni = System.getProperty("camry.jni") ?: return false
        return File(jni).exists() && Crypto.load(null, jni, "/usr/lib/libboringssl.dylib") == null
    }
}
