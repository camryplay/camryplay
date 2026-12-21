package com.camry.play

import android.os.Binder
import android.os.IBinder
import android.os.MemoryFile
import android.os.Parcel
import android.system.ErrnoException
import android.system.Os
import java.io.FileDescriptor
import java.io.IOException

/**
 * 系统里跨进程传一块数据用的「共享内存」对象（原生那一层的 IMemory / IMemoryHeap）。
 * 蓝牙服务收发串口数据都用它，而这一版系统没有给应用用的现成类，所以按它的传输格式自己接：
 * 一块内存对外是两个 binder：一个答「在哪个堆里、从哪到哪」，一个答「堆的文件句柄」。
 *
 * 只在蓝牙串口上用，一次几十到几百字节，不在热路径上。
 */
internal object Shared {
    private const val MEMORY = "android.utils.IMemory"
    private const val HEAP = "android.utils.IMemoryHeap"
    private const val GET = IBinder.FIRST_CALL_TRANSACTION

    /** 把别人给的一块内存读出来。读不到给 null。 */
    fun read(memory: IBinder): ByteArray? {
        var heap: IBinder? = null
        var offset = 0
        var size = 0
        if (!ask(memory, MEMORY) { heap = it.readStrongBinder(); offset = it.readInt(); size = it.readInt() }) return null
        val h = heap ?: return null
        if (size <= 0 || size > 0x10000 || offset < 0) return null
        var out: ByteArray? = null
        ask(h, HEAP) { r ->
            val fd = r.readFileDescriptor() ?: return@ask
            try {
                r.readInt()                    // 堆的大小
                r.readInt()                    // 读写标志
                val base = r.readInt()         // 堆在文件里从哪开始
                val buf = ByteArray(size)
                var got = 0
                while (got < size) {
                    val n = Os.pread(fd.fileDescriptor, buf, got, size - got, (base + offset + got).toLong())
                    if (n <= 0) break
                    got += n
                }
                if (got == size) out = buf
            } catch (e: ErrnoException) {
                Logs.warn("共享内存读不出来：${e.message}")
            } finally {
                try {
                    fd.close()
                } catch (e: IOException) {
                }
            }
        }
        return out
    }

    private inline fun ask(to: IBinder, name: String, read: (Parcel) -> Unit): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(name)
            if (!to.transact(GET, data, reply, 0)) return false
            read(reply)
            return true
        } catch (e: android.os.RemoteException) {
            return false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** 我们给别人的一块内存：[bytes] 的前 [len] 字节。用完 [close]。 */
    class Block(bytes: ByteArray, len: Int) : Binder() {
        private val file = MemoryFile(null, len)
        private val size = len
        private val fd: FileDescriptor

        init {
            file.writeBytes(bytes, 0, 0, len)
            // 这一版系统里取句柄的方法不对应用公开
            fd = MemoryFile::class.java.getMethod("getFileDescriptor").invoke(file) as FileDescriptor
        }

        private val heap = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != GET || reply == null) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(HEAP)
                reply.writeFileDescriptor(fd)
                reply.writeInt(size)
                reply.writeInt(1)              // 只读：对方照这个来映射
                reply.writeInt(0)
                return true
            }
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != GET || reply == null) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(MEMORY)
            reply.writeStrongBinder(heap)
            reply.writeInt(0)
            reply.writeInt(size)
            return true
        }

        fun close() = file.close()
    }
}
