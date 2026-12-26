package com.camry.play

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException

/**
 * 投屏时切到爱趣听的音源（仪表上叫 CarPlay），只出来我们的界面：原厂的音频应用这时会去打开爱趣听，
 * 不拦的话它先盖上来，[Boot.flow] 再跳回去，看着就是闪几下。跟着「自动打开」开关走。
 *
 * 原厂打开哪个应用，都问页面管理（CarModeService）的一张表，它有接口能给某一页另写一条。我们把「爱趣听」那条写成：
 * - 我们不在前面：打开我们。原厂桌面上的爱趣听，投屏时点开也是我们。
 * - 我们在前面：包名空着，它打不开，什么都不出来。写成打开我们的话，它等不到页面变化，要卡满 5 秒，这期间别的页面切不过去。
 * - 不在投屏，或者开关关着：擦掉，爱趣听照原样打开。
 *
 * 爱趣听被禁用、卸载了也一样用。表在它的内存里，断电就没了；投屏中途我们没了，下次启动时擦掉。
 * 对它的调用都在车机线程上，只在上面三种情况互相变的时候调一次。
 */
internal object FlowPage : ServiceConnection {
    private const val PACKAGE = "jp.pioneer.ceam.carmodeservice"
    private const val API = "$PACKAGE.ICarModeStub"
    private const val GO = 3
    private const val GET = 6
    private const val SET = 8

    /** 表里的两页：爱趣听，和「丰云悦享」（就是我们的包名）。桌面启动时登记的。 */
    internal const val FLOW = "COM_TENCENT_WECARFLOW"
    internal const val OURS = "COM_GTMC_APP_FENGYUNYX_B819"

    /** 原厂设置里的「蓝牙」页，配对手机在那里做。原厂的电话页也是这样跳过去的。 */
    internal const val BLUETOOTH = "MM_09_04_01"

    internal const val STOCK = 0
    internal const val NOTHING = 1
    internal const val US = 2

    @Volatile private var manager: IBinder? = null
    @Volatile private var casting = false
    private var now = -1        // 现在写着哪一种，-1 是不知道。只在车机线程上动

    private val changed: (Pref) -> Unit = { if (it === Prefs.AUTO_OPEN) sync() }

    /** app 启动时在主线程调一次。 */
    fun start(context: Context) {
        Prefs.unlisten(changed)
        Prefs.listen(changed)
        val intent = Intent().setClassName(PACKAGE, "$PACKAGE.carmodeservice.MCarModeService")
        val ok = try {
            context.applicationContext.bindService(intent, this, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            false
        }
        if (!ok) Logs.warn("连不上原厂的页面管理，切到爱趣听时它会先出来")
    }

    /** 投屏开始、结束。 */
    fun cast(on: Boolean) {
        casting = on
        sync()
    }

    /** 我们到了前面，或者离开了。 */
    fun moved() {
        if (casting) sync()
    }

    /** 连上了，或者它重启过：表里是什么不知道，重新写。 */
    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
        manager = binder
        Car.onSource {
            now = -1
            push()
        }
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        manager = null
    }

    private fun sync() = Car.onSource { push() }

    /** 打开原厂的蓝牙设置。 */
    fun bluetooth() = Car.onSource {
        val problem = try {
            if (go(BLUETOOTH)) null else "没连上页面管理"
        } catch (e: RemoteException) {
            "$e"
        } catch (e: RuntimeException) {
            "$e"
        }
        if (problem == null) Logs.core("打开原厂的蓝牙设置") else Logs.warn("打不开原厂的蓝牙设置：$problem")
    }

    /** 请页面管理跳到原厂的这一页。内容照原厂自己跳页时写的。 */
    internal fun go(view: String): Boolean {
        val to = manager ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(API)
            data.writeInt(1)
            data.writeString(view)
            data.writeInt(1)                    // 往前跳
            data.writeInt(0)
            data.writeStringList(emptyList())   // 中间插的页
            data.writeInt(0)
            data.writeByte(0)
            data.writeInt(-1)                   // 哪一层，由它定
            data.writeString("")                // 从哪一页来
            data.writeString("")
            to.transact(GO, data, reply, 0)
            reply.readException()
            return true
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** 表里不是现在该有的样子就改。 */
    internal fun push() {
        val to = manager ?: return
        val want = if (!casting || !Prefs.on(Prefs.AUTO_OPEN)) STOCK else if (Video.front) NOTHING else US
        if (want == now) return
        try {
            if (write(to, want)) now = want else Logs.warn("原厂的页面表里没有我们那一页")
        } catch (e: RemoteException) {
            Logs.warn("改不了原厂的页面表：$e")
        } catch (e: RuntimeException) {
            Logs.warn("改不了原厂的页面表：$e")
        }
    }

    /** 照抄我们那一条，只有包名可能换成空的。没有那一条返回 false。 */
    private fun write(to: IBinder, want: Int): Boolean {
        val ask = Parcel.obtain()
        val ours = Parcel.obtain()
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(API)
            data.writeString(FLOW)
            if (want == STOCK) data.writeInt(0) else {
                ask.writeInterfaceToken(API)
                ask.writeString(OURS)
                to.transact(GET, ask, ours, 0)
                ours.readException()
                if (ours.readInt() == 0) return false
                data.writeInt(1)
                data.writeString(ours.readString())     // 页名
                data.writeString(ours.readString())     // 屏幕
                val us = ours.readString()
                data.writeString(if (want == US) us else "")
                data.appendFrom(ours, ours.dataPosition(), ours.dataAvail())
            }
            to.transact(SET, data, reply, 0)
            reply.readException()
            return true
        } finally {
            ask.recycle()
            ours.recycle()
            data.recycle()
            reply.recycle()
        }
    }
}
