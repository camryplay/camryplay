package com.camry.play

/**
 * 连接状态和四段用时。只在主线程读写；连接代码在别的线程里拿到结果后投递到主线程再调这里。
 * 四段是：蓝牙（iAP2 链路建立）、鉴权、Wi-Fi（手机入网）、画面（首帧）。
 */
object Session {
    const val IDLE = 0
    const val CONNECTING = 1
    const val CONNECTED = 2
    const val FAILED = 3
    const val STAGES = 4

    var state = IDLE
        private set
    var phone = ""
        private set

    /** 正在进行的阶段；失败时是停在哪一段。 */
    var stage = 0
        private set

    /** 失败时出问题的是哪一段。一般就是停下的那一段；热点是和前两段同时准备的，它坏了算 Wi-Fi 的。 */
    var broken = 0
        private set

    /** 这一次各段用时（毫秒）。连接中只有前 [stage] 段有值。 */
    val ms = IntArray(STAGES)

    /** 上一次完整连接的各段用时。全是 0 表示还没有过。 */
    val prev = IntArray(STAGES)

    var startedAt = 0L
        private set
    var stageStartedAt = 0L
        private set
    var error = ""
        private set
    var hint = ""
        private set

    /** 失败的那一段等了多久（毫秒）。 */
    var waited = 0
        private set

    private var complete = false
    private val listeners = ArrayList<Runnable>()

    fun listen(l: Runnable) {
        listeners.add(l)
    }

    fun unlisten(l: Runnable) {
        listeners.remove(l)
    }

    fun total(a: IntArray): Int = a[0] + a[1] + a[2] + a[3]

    /** 发现手机，开始连接。[now] 用开机以来的毫秒数。 */
    fun begin(phone: String, now: Long) {
        keep()
        this.phone = phone
        state = CONNECTING
        stage = 0
        ms.fill(0)
        startedAt = now
        stageStartedAt = now
        error = ""
        hint = ""
        changed()
    }

    /** 知道是哪台手机了。已经在计时（用户点了连接、重起热点以后重连）的接着计，不从头来；正投着屏的不打扰。 */
    fun found(phone: String, now: Long) {
        if (state == CONNECTED) return
        if (state != CONNECTING) return begin(phone, now)
        this.phone = phone
        changed()
    }

    /** 连接中要用户做点什么时，在界面上说一声。这一段完成就收起。 */
    fun advise(hint: String) {
        if (state != CONNECTING || this.hint == hint) return
        this.hint = hint
        changed()
    }

    /** 当前这一段完成。最后一段完成就是已连接。 */
    fun stageDone(now: Long) {
        if (state != CONNECTING) return
        ms[stage] = (now - stageStartedAt).toInt()
        stageStartedAt = now
        hint = ""
        if (stage == STAGES - 1) {
            state = CONNECTED
            complete = true
            // 这时就存：投着屏车机断电、app 被关是常事，等断开再存就存不上，下次还按很早以前的排
            Prefs.saveTimes(ms)
        } else {
            stage++
        }
        changed()
    }

    /** 第 [n] 段（从 0 数）到了：把它和它前面还没完成的段都记成完成。 */
    fun reach(n: Int, now: Long) {
        while (state == CONNECTING && stage <= n) stageDone(now)
    }

    fun fail(error: String, hint: String, now: Long, broken: Int = stage) {
        if (state != CONNECTING) return
        state = FAILED
        this.broken = broken
        this.error = error
        this.hint = hint
        waited = (now - stageStartedAt).toInt()
        changed()
    }

    /** 断开，或取消连接。 */
    fun end() {
        if (state == IDLE) return
        keep()
        state = IDLE
        changed()
    }

    /** 把刚结束的完整连接记成「上次」。 */
    private fun keep() {
        if (!complete) return
        complete = false
        ms.copyInto(prev)
    }

    private fun changed() {
        for (i in listeners.indices) listeners[i].run()
    }
}
