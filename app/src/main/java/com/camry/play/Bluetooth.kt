package com.camry.play

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import com.camry.play.carplay.Iap2Session
import java.util.ArrayDeque
import java.io.File
import java.io.IOException

/**
 * 蓝牙。用车机原厂的蓝牙栈，我们只做两件事：
 * 启动时替蓝牙服务把它漏掉的「串口回调」补登记上（[register]），然后在手机的 iAP2 串口上收发数据。
 *
 * 都在自己的一条线程（bt）上做；回调来自 binder 线程，转到这条线程上再处理。
 */
internal object Bluetooth : IBinder.DeathRecipient {
    private const val SERVICE = "jp.pioneer.ceam.Blueforce.manage"
    private const val RUN = "/data/data/" + BuildConfig.APPLICATION_ID + "/files/run"
    private const val BTREG = "/data/data/" + BuildConfig.APPLICATION_ID + "/lib/libbtreg.so"

    /**
     * 补登记。结果那一行写在运行目录里（root 通道只带得回成没成功）。
     * 这个小程序自己会核对固件、已经登记过就什么都不做，所以每次启动都跑。
     */
    internal const val REGISTER = "cd $RUN || exit 1; $BTREG > btreg.txt 2> /dev/null; r=\$?; chmod 644 btreg.txt; exit \$r"

    /** 外面的东西，测试时换成假的。 */
    internal interface Outside {
        fun root(cmd: String): String?
    }

    /** 给调试页看：第一个字符 + 正常、- 异常、? 还没做。 */
    @Volatile var state = "?未启动"; private set

    private var bt: Handler? = null
    private lateinit var app: Context
    private var service: IBinder? = null
    private var retries = 0

    /** app 启动时在主线程调一次。 */
    fun start(context: Context) {
        app = context.applicationContext
        val t = HandlerThread("bt")
        t.start()
        bt = Handler(t.looper).also { it.post(::attach) }
    }

    /** 找到蓝牙服务，补登记，盯着它是不是重启了。 */
    private fun attach() {
        val s = find()
        if (s == null) {
            // 蓝牙服务刚重启时会有一小会儿找不到：隔一会儿再找，找几次就不找了
            state = "-找不到蓝牙服务"
            if (retries++ < 5) bt?.postDelayed(::attach, 1000L shl retries) else Logs.warn("找不到蓝牙服务，蓝牙用不了")
            return
        }
        retries = 0
        service = s
        try {
            s.linkToDeath(this, 0)
        } catch (e: RemoteException) {
            bt?.postDelayed(::attach, 1000)
            return
        }
        val problem = register(File(app.filesDir, "run"), object : Outside {
            override fun root(cmd: String) = Root.run(cmd)
        })
        if (problem != null) {
            state = "-$problem"
            Logs.warn("蓝牙串口用不了：$problem")
            return
        }
        state = "+串口回调已登记"
        join(s)
    }

    // ---------------------------------------------------------------- 和蓝牙服务说话

    /**
     * 蓝牙服务的接口名（和服务名是同一个）、它回调我们用的接口名、我们报给它的客户端编号。
     * 编号 0 是车机自己的主客户端、8 是它留给第 8 个串口的专用接收方，都不能用。
     */
    private const val NOTIFY = "jp.pioneer.ceam.Bluenotify.manage"
    private const val CLIENT = 9

    // 调用编号。照蓝牙服务实际分发的编号写，挨着的编号里有清空配对、重置蓝牙这类调用，不能凭规律推。
    private const val JOIN = 1
    private const val ADDRESS = 16
    private const val HANDSFREE_DEVICE = 27
    private const val SPP_CONNECTED = 53
    private const val GET_SPP_APPLE = 62
    private const val DEVICE_CONNECT = 63
    private const val DEVICE_CONNECTED = 65
    private const val DEVICE_ADDRESS = 74
    private const val DEVICE_NAME = 75
    private const val DEVICE_PROFILES = 80
    private const val DEVICE_SETTING = 81
    private const val COMMAND = 157
    private const val DEVICE_TYPE = 104
    private const val CONNECT_PROFILE = 100

    /**
     * 「要用的服务」里串口的那几位，和我们加上去的那一位。
     *
     * 加哪一位有讲究。串口连上以后蓝牙服务会把这几位广播出去，原厂的 connectmanager 收到后按位去调各自的处理对象：
     * 0x10 那一位的对象在这台车机上是空的，它一调就崩（每次开机第一次连接崩一次，实测）；它崩了以后 vold 手里那条
     * 连接成了死连接，vold 不会放掉它，从此空转到重启，连带系统日志每小时往盘上写约 1.5 GB。
     * 0x20、0x40 有处理对象，会牵出原厂的别的功能。0x80 它不认识，只记一行日志就返回，所以用 0x80。
     */
    private const val SERIAL_BITS = 0xf0
    private const val SERIAL_BIT = 0x80
    private const val APPLE = 1

    /**
     * 为了连串口去改手机「要用的服务」。这个设定存在车机的蓝牙数据库里，是持久的改动，所以用完改回去。
     * 用户 2026-12-21 批准了这个做法。
     */
    private const val BORROW = true
    private const val PORT_CONNECT = 133
    private const val PORT_STATUS = 134
    private const val PORT_DISCONNECT = 135
    private const val PORT_WRITE = 136
    private const val PORT_ADDRESS = 140
    private const val PORT_CONNECTABLE = 141
    private const val PAIRED = 153

    /** 调用没发出去，或者服务没按格式回。 */
    private const val BROKEN = Int.MIN_VALUE

    /** 一次调用：请求里接口名后面的内容由 [fill] 写；回的第一个数是结果码（0 是成功），后面的由 [read] 读。 */
    private inline fun call(code: Int, fill: (Parcel) -> Unit, read: (Parcel) -> Unit): Int {
        val s = service ?: return BROKEN
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE)
            fill(data)
            if (!s.transact(code, data, reply, 0) || reply.dataAvail() < 4) return BROKEN
            val ret = reply.readInt()
            if (ret == 0) read(reply)
            return ret
        } catch (e: RemoteException) {
            return BROKEN
        } catch (e: RuntimeException) {
            return BROKEN
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun number(code: Int, arg: Int = NONE): Int {
        var v = BROKEN
        call(code, { if (arg != NONE) it.writeInt(arg) }) { v = it.readInt() }
        return v
    }

    private fun text(code: Int, arg: Int = NONE): String {
        var v = ""
        call(code, { if (arg != NONE) it.writeInt(arg) }) { v = string8(it) }
        return v
    }

    private const val NONE = Int.MIN_VALUE + 1

    /**
     * 「扩展命令」那个调用：命令号后面跟参数，回的只有结果本身，出错是整个调用失败。
     * 返回它回的那个数；没回东西（只是去做一件事的命令）算 0。
     */
    private fun command(cmd: Int, arg: Int, arg2: Int = NONE): Int {
        val s = service ?: return BROKEN
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE)
            data.writeInt(cmd)
            data.writeInt(arg)
            if (arg2 != NONE) data.writeInt(arg2)
            if (!s.transact(COMMAND, data, reply, 0)) return BROKEN
            return if (reply.dataAvail() >= 4) reply.readInt() else 0
        } catch (e: RemoteException) {
            return BROKEN
        } catch (e: RuntimeException) {
            return BROKEN
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** 蓝牙服务的字符串：字节数，然后是内容加一个结尾的 0，补齐到 4 的倍数。空串只有一个 0。 */
    internal fun string8(p: Parcel): String {
        val n = p.readInt()
        if (n <= 0 || n > 4096) return ""
        val bytes = ByteArray((n + 4) / 4 * 4)
        for (i in bytes.indices step 4) {
            val w = p.readInt()
            for (k in 0 until 4) bytes[i + k] = (w shr 8 * k).toByte()
        }
        return String(bytes, 0, n)
    }

    /** 蓝牙服务通知我们用的 binder。它调过来在 binder 线程上，这里只把内容取出来，转到 bt 线程。 */
    private val notify = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code < 1 || code > 17) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(NOTIFY)
            if (code == 17) return true                       // 它问串口连接结果要不要同步，不用答
            val msg = data.readInt()
            val n = IntArray(5)
            var text = ""
            var bytes: ByteArray? = null
            when (code) {
                1, 2, 3 -> for (i in 0 until code) n[i] = data.readInt()
                4 -> for (i in 0 until 5) n[i] = data.readInt()
                5 -> {
                    n[0] = data.readInt()
                    bytes = data.readStrongBinder()?.let { Shared.read(it) }
                }
                6 -> text = string8(data)
                7 -> {
                    n[0] = data.readInt()
                    text = string8(data)
                }
                16 -> {
                    n[0] = data.readInt()
                    bytes = data.createByteArray()
                }
                else -> return true                           // 电话本、通话这些，用不上
            }
            bt?.post { event(msg, n, text, bytes) }
            return true
        }
    }

    /** 把我们登记成蓝牙服务的一个客户端，然后看一眼现在的状态。 */
    private fun join(s: IBinder) {
        val ret = call(JOIN, { it.writeInt(Process.myPid()); it.writeStrongBinder(notify); it.writeInt(CLIENT) }) {}
        if (ret != 0) {
            state = "-蓝牙服务不收我们（$ret）"
            Logs.warn("登记成蓝牙服务的客户端没成功：$ret")
            return
        }
        Cast.bluetooth = text(ADDRESS)
        Logs.core("蓝牙已接上，车机地址 ${Cast.bluetooth}")
        look()
        // 上次没来得及收的：还连着的串口、没改回去的设定
        var closing = false
        if (number(PORT_STATUS, APPLE_PORT) == CONNECTED) {
            val r = call(PORT_DISCONNECT, { it.writeInt(APPLE_PORT) }) {}
            Logs.v { "蓝牙：上次留下的串口还连着，断开它，结果 $r" }
            closing = r == 0
        }
        giveBack()
        phones()
        // 手机可能早就连着了。串口正在断的话等它断了（[PORT_DOWN]）再连
        near = maxOf(number(HANDSFREE_DEVICE), 0)
        if (near <= 0 || !Prefs.on(Prefs.AUTO_CONNECT)) return
        if (closing) {
            dialing = true
            again = true
        } else {
            dial(false)
        }
    }

    /** 现在的状态记进详细日志。 */
    private fun look() {
        Logs.v { "蓝牙：苹果串口开关 ${number(GET_SPP_APPLE)}，有串口连着 ${number(SPP_CONNECTED)}，串口可连 ${number(PORT_CONNECTABLE)}，电话那一路的手机 ${number(HANDSFREE_DEVICE)}" }
        for (port in 0..8) {
            val st = number(PORT_STATUS, port)
            Logs.v { "蓝牙：串口 $port 状态 $st 对方 ${text(PORT_ADDRESS, port)}" }
        }
        call(PAIRED, {}) { r ->
            for (i in 0 until 9) {
                val a = string8(r)
                val b = string8(r)
                val c = r.readInt()
                if (a.isNotEmpty() || b.isNotEmpty()) Logs.v { "蓝牙：配对表 $i：$a / $b / $c" }
            }
        }
        for (dev in 1..6) {
            val name = text(DEVICE_NAME, dev)
            if (name.isEmpty()) continue
            Logs.v { "蓝牙：手机 $dev $name ${text(DEVICE_ADDRESS, dev)} 连着 ${number(DEVICE_CONNECTED, dev)} 连着的服务 ${number(DEVICE_PROFILES, dev)} 设定要用的服务 ${number(DEVICE_SETTING, dev)} 类型 ${command(DEVICE_TYPE, dev)}" }
        }
    }

    // 通知的编号
    private const val DEVICE_UP = 0xcf
    private const val DEVICE_DOWN = 0xd1
    private const val DATA = 0x1f4
    private const val PORT_UP = 0x1f6
    private const val PORT_DOWN = 0x1f7
    private const val WRITTEN = 0x1f8
    private const val BONDS = 0x69

    /** 串口状态里「连着」的那个值。 */
    private const val CONNECTED = 1

    /** 手机的编号从 1 起，蓝牙服务最多认这么多。 */
    private const val DEVICES = 35

    /** 车机去连手机的 iAP2 串口时用的端口号：蓝牙服务的端口表里第 0 个是苹果的那个服务。 */
    private const val APPLE_PORT = 0

    private fun event(msg: Int, n: IntArray, text: String, bytes: ByteArray?) {
        if (msg != DATA) Logs.v { "蓝牙通知 0x${Integer.toHexString(msg)}：${n.joinToString(" ")} $text" }
        when (msg) {
            // 手机连上了车机（电话或音乐那一路）：这时去连它的串口
            // 这条通知不只在手机刚连上时来：我们改它的服务设定也会招来一条。只认「从没连着变成连着」
            DEVICE_UP -> if (n[0] != near) {
                near = n[0]
                phones()
                if (Prefs.on(Prefs.AUTO_CONNECT)) dial(false)
            }
            DEVICE_DOWN -> {
                near = maxOf(number(HANDSFREE_DEVICE), 0)
                phones()
            }
            BONDS -> phones()
            // 串口连接的结果：第一个数是端口，第二个 0 是连上了，第三个是哪台手机
            PORT_UP -> if (n[1] == 0) opened(n[0], n[2]) else closed("串口没连上（${n[1]}）")
            PORT_DOWN -> if (again && port < 0 && n[0] == APPLE_PORT) {
                again = false
                dialing = false
                dial(false)
            } else if (n[0] == port) {
                closed("串口断了")
            }
            DATA -> if (n[0] == port && bytes != null) {
                Logs.v { "蓝牙串口收到 ${bytes.size} 字节：" + bytes.take(24).joinToString("") { "%02x".format(it) } }
                session?.onBytes(bytes, 0, bytes.size, SystemClock.uptimeMillis())
                arm()
            }
            // 一次写完成了：那块内存蓝牙服务已经用完
            WRITTEN -> sent.poll()?.close()
        }
    }

    // ---------------------------------------------------------------- 手机的 iAP2 串口（都在 bt 线程上）

    private val main = Handler(android.os.Looper.getMainLooper())
    private var port = -1
    private var session: Iap2Session? = null
    private var dialing = false

    /** 蓝牙连着车机的那台手机的编号，没有是 0。 */
    private var near = 0

    /** 正等上次留下的串口断开，断了要接着连。 */
    private var again = false

    /** 交给蓝牙服务、它还没用完的内存块，按写的顺序。 */
    private val sent = ArrayDeque<Shared.Block>()
    private val tick = Runnable {
        session?.tick(SystemClock.uptimeMillis())
        arm()
    }

    /**
     * 让车机去连手机的 iAP2 串口。
     * 蓝牙服务只肯连「要用的服务」里带串口的手机，而手机配对后默认只有电话和音乐。
     * 所以先给它加上串口那一位（原来的值记一笔），串口断开后改回去（[giveBack]）。
     */
    private fun dial(asked: Boolean) {
        // 用户点的不陪着等那条迟迟不断的旧串口
        if (asked && again) {
            again = false
            dialing = false
        }
        if (port >= 0 || dialing) return
        val why = dialNow()
        if (why == null) return
        Logs.v { "蓝牙：没去连串口，$why" }
        // 自己发现手机时连不了就算了；用户点的要让他看到为什么
        if (!asked) return
        val now = SystemClock.uptimeMillis()
        main.post {
            Session.begin("iPhone", now)
            Session.fail("蓝牙连不上", why, now)
        }
    }

    /** 发起串口连接。发起了返回 null，没发起返回原因。 */
    private fun dialNow(): String? {
        // 热点没起来就把名称密码发给手机，手机找不到热点，要过好几秒才再找
        if (!Hotspot.up) return "热点还没起来"
        val dev = number(HANDSFREE_DEVICE)
        if (dev <= 0) return "手机的蓝牙还没连上车机"
        if (command(DEVICE_TYPE, dev) != APPLE) return "连着的不是 iPhone"
        val setting = number(DEVICE_SETTING, dev)
        if (setting < 0 || setting > 0xff) return "读不到这台手机的蓝牙设定"
        if (setting and SERIAL_BITS == 0) {
            if (!BORROW) return "这台手机在车机里没开串口（设定 $setting）"
            if (!Undo.of(app).note(Undo.PROFILES, dev shl 8 or setting)) return "记不下要还原的设定"
            val r = command(CONNECT_PROFILE, dev, setting or SERIAL_BIT)
            Logs.v { "蓝牙：手机 $dev 要用的服务 $setting → ${setting or SERIAL_BIT}，结果 $r，现在是 ${number(DEVICE_SETTING, dev)}" }
        }
        // 以前留下的串口还连着（没走到我们这里就断不掉）：先断开，等它断了（[PORT_DOWN]）再连
        if (number(PORT_STATUS, APPLE_PORT) == CONNECTED) {
            val r = call(PORT_DISCONNECT, { it.writeInt(APPLE_PORT) }) {}
            Logs.v { "蓝牙：串口还连着上次的，先断开，结果 $r" }
            if (r == 0) {
                dialing = true
                again = true
                return null
            }
        }
        val ret = call(PORT_CONNECT, { it.writeInt(APPLE_PORT) }) {}
        Logs.v { "蓝牙：发起串口连接，结果 $ret" }
        dialing = ret == 0
        if (dialing) return null
        giveBack()
        return "车机的蓝牙不肯连串口（$ret）"
    }

    /** 配对过的手机重读一遍，交给界面。 */
    private fun phones() {
        val list = ArrayList<Phone>(4)
        for (dev in 1..DEVICES) {
            val address = text(DEVICE_ADDRESS, dev)
            if (address.isEmpty()) continue
            Logs.v { "蓝牙：配对的手机，编号 $dev，$address" }
            // 同一台手机会占不止一个编号
            if (list.any { it.address == address }) continue
            list.add(Phone(text(DEVICE_NAME, dev).ifEmpty { address }, address, 0, number(DEVICE_CONNECTED, dev) == 1))
        }
        main.post {
            Link.phones.clear()
            Link.phones.addAll(list)
        }
    }

    /** 把改过的「要用的服务」改回原来的值。没改过就什么都不做。 */
    private fun giveBack() {
        val undo = Undo.of(app)
        val v = undo.noted(Undo.PROFILES)
        if (v < 0) return
        val dev = v shr 8
        val r = command(CONNECT_PROFILE, dev, v and 0xff)
        val now = number(DEVICE_SETTING, dev)
        Logs.v { "蓝牙：手机 $dev 要用的服务改回 ${v and 0xff}，结果 $r，现在是 $now" }
        // 改回去了，或者这台手机已经不在配对表里（没有东西可改了）
        if (now == (v and 0xff) || now == BROKEN || now < 0) undo.done(Undo.PROFILES) else Logs.warn("手机的蓝牙服务设定没改回去，下次启动再改")
    }

    /**
     * 界面上点了连接或重试。主线程上调。[address] 是要连的那台手机，空的是「现在蓝牙连着的那台」。
     * 那台手机蓝牙还没连着车机时先让车机去连它，连上了（[DEVICE_UP]）再连串口。
     */
    fun connect(address: String) {
        bt?.post {
            if (address.isNotEmpty()) {
                for (dev in 1..DEVICES) {
                    if (text(DEVICE_ADDRESS, dev) != address) continue
                    if (number(DEVICE_CONNECTED, dev) == 1) break
                    val r = call(DEVICE_CONNECT, { it.writeInt(dev) }) {}
                    Logs.v { "蓝牙：让车机去连手机 $dev，结果 $r" }
                    if (r == 0) return@post
                    break
                }
            }
            dial(true)
        }
    }

    /** 热点起来了：手机要是早就在等，现在去连。哪条线程都能调。 */
    fun hotspotUp() {
        bt?.post { if (near > 0 && Prefs.on(Prefs.AUTO_CONNECT)) dial(false) }
    }

    /** 手机已经连上 Wi-Fi、iAP2 改走投屏隧道了：蓝牙串口用完了，断开它。哪条线程都能调。 */
    fun release() {
        bt?.post {
            if (port < 0) return@post
            val r = call(PORT_DISCONNECT, { it.writeInt(port) }) {}
            Logs.v { "蓝牙：断开串口，结果 $r" }
            closed("手机已改走 Wi-Fi，串口用完了")
        }
    }

    private fun opened(p: Int, dev: Int) {
        dialing = false
        if (port >= 0) return
        val cfg = Cast.iap(false)
        if (cfg == null) {
            Logs.warn("手机的串口连上了，但投屏还没准备好")
            return
        }
        port = p
        val name = text(DEVICE_NAME, dev).ifEmpty { "iPhone" }
        val now = SystemClock.uptimeMillis()
        Logs.core("$name 的蓝牙串口连上了（端口 $p）")
        main.post { Session.begin(name, now) }
        val s = Iap2Session(cfg, Chip.mfi, io)
        session = s
        s.start(now)
        arm()
    }

    private fun closed(reason: String) {
        dialing = false
        again = false
        if (port < 0) {
            Logs.v { "蓝牙：$reason" }
            giveBack()
            return
        }
        port = -1
        session?.close()
        session = null
        bt?.removeCallbacks(tick)
        while (true) (sent.poll() ?: break).close()
        Logs.core("蓝牙串口：$reason")
        giveBack()
        val now = SystemClock.uptimeMillis()
        // 手机连上 Wi-Fi 以后蓝牙串口断开是正常的；还没到那一步就断了才算失败
        main.post { if (Session.state == Session.CONNECTING && Session.stage < 2) Session.fail("蓝牙串口断了", reason, now) }
    }

    private fun arm() {
        val h = bt ?: return
        h.removeCallbacks(tick)
        val at = session?.nextDeadline() ?: return
        if (at != Long.MAX_VALUE) h.postAtTime(tick, at)
    }

    private val io = object : Iap2Session.Io {
        override fun write(buf: ByteArray, len: Int) {
            val s = service ?: return
            val block = try {
                Shared.Block(buf, len)
            } catch (e: Exception) {
                Logs.warn("蓝牙串口写不出去：${e.message}")
                return
            }
            sent.add(block)
            Logs.v { "蓝牙串口写 $len 字节：" + buf.take(minOf(len, 24)).joinToString("") { "%02x".format(it) } }
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(SERVICE)
                data.writeInt(port)
                data.writeStrongBinder(block)
                s.transact(PORT_WRITE, data, null, IBinder.FLAG_ONEWAY)
            } catch (e: RemoteException) {
            } finally {
                data.recycle()
            }
        }

        override fun onStage(stage: Int) {
            val now = SystemClock.uptimeMillis()
            when (stage) {
                Iap2Session.LINK -> main.post { Session.reach(0, now) }
                Iap2Session.AUTHENTICATED -> {
                    Logs.core("蓝牙上的 iAP2 鉴权通过")
                    main.post { Session.reach(1, now) }
                }
                else -> Logs.core("已把热点和投屏入口发给手机")
            }
        }

        // 曲目和导航等手机连上 Wi-Fi 以后在投屏隧道里收，这里不用
        override fun onTrack(s: Iap2Session) {}
        override fun onRoute(s: Iap2Session) {}

        override fun onClosed(reason: String) {
            Logs.warn("蓝牙上的 iAP2 断了：$reason")
            if (port >= 0) call(PORT_DISCONNECT, { it.writeInt(port) }) {}
        }

        override fun log(msg: String) = Logs.core(msg)
    }

    /** 蓝牙服务没了（它重启了）：登记跟着没了，等它回来再补。在 binder 线程上。 */
    override fun binderDied() {
        Logs.warn("蓝牙服务重启了，等它回来重新登记")
        state = "?蓝牙服务重启中"
        bt?.post {
            service = null
            retries = 0
            bt?.postDelayed(::attach, 1000)
        }
    }

    /** 补登记的步骤。null 是登记在了，否则是原因。 */
    internal fun register(dir: File, o: Outside): String? {
        val out = File(dir, "btreg.txt")
        try {
            dir.mkdirs()
            dir.setExecutable(true, false)
            out.delete()
        } catch (e: SecurityException) {
            return "写不了运行目录"
        }
        val problem = o.root(REGISTER)
        val line = try {
            out.readText().trim()
        } catch (e: IOException) {
            ""
        }
        return when {
            line.startsWith("ok ") -> {
                if (line != "ok 早就登记了") Logs.core("蓝牙串口回调：${line.substring(3)}")
                null
            }
            line.startsWith("no ") -> line.substring(3)
            else -> "补登记的程序没有跑起来" + if (problem != null) "（$problem）" else ""
        }
    }

    private fun find(): IBinder? = try {
        Class.forName("android.os.ServiceManager").getMethod("checkService", String::class.java).invoke(null, SERVICE) as? IBinder
    } catch (e: Exception) {
        null
    }
}
