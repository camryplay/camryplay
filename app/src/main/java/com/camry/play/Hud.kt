package com.camry.play

/**
 * 手机给的导航动作 → 仪表认的图标编号。
 *
 * 仪表有两套编号，跟车机当前选的地图走：选高德时用高德的图标号加 1000，选腾讯时用腾讯的编号。
 * 只用实车上画对了的那些编号。两套都没有的动作（不转、轮渡、上匝道、换高速）按直行画。
 * 下匝道不带方向，国内出口基本在右边，按靠右画。
 * 国内靠右行驶：掉头按左掉头。靠左靠右在腾讯那套里有专门的岔路图标，高德那套按左前右前画。
 *
 * 环岛：仪表只有一种画法（环岛标记加直行箭头），所以进环岛、出环岛、第几个出口都发同一个编号，
 * 高德那套是 1012，腾讯那套是 51，出口序号那一栏不填。
 * 高德的 1011、腾讯的 5 名字上是「进环岛」，实车上只画普通箭头，不用。
 */
object Turns {
    // 下标是手机的动作编号（0–53）。
    private val AMAP = byteArrayOf(
        9, 2, 3, 9, 8, 9, 12, 12, 5, 9,             // 0 不转 1 左 2 右 3 直行 4 掉头 5 沿路 6 进环岛 7 出环岛 8 下匝道 9 上匝道
        15, 9, 15, 4, 5, 9, 9, 9, 8, 8,             // 10 到终点 11 出发 12 到达 13 靠左 14 靠右 15–17 轮渡 18 出发掉头 19 环岛掉头
        2, 3, 4, 5, 15, 15, 8, 15,                  // 20/21 路尽头左右 22/23 高速出口左右 24/25 到达在左右 26 掉头 27 到达
        12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12,   // 28–46 环岛第 n 个出口
        6, 7, 4, 5, 9, 4, 5,                        // 47/48 左后右后 49/50 左前右前 51 换高速 52/53 换高速靠左靠右
    )
    private val TENCENT = byteArrayOf(
        1, 2, 3, 1, 4, 1, 51, 51, 28, 1,
        60, 1, 60, 18, 28, 1, 1, 1, 4, 4,
        2, 3, 10, 20, 60, 60, 4, 60,
        51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51, 51,
        30, 40, 10, 20, 1, 18, 28,
    )

    /** 发给仪表的图标编号。[amap] 是车机当前选的地图是不是高德。不认识的动作返回「无效」（高德 1000，腾讯 0），仪表不画。 */
    fun code(maneuver: Int, amap: Boolean): Int {
        val known = maneuver in AMAP.indices
        return if (amap) 1000 + (if (known) AMAP[maneuver].toInt() else 0) else if (known) TENCENT[maneuver].toInt() else 0
    }

    fun known(maneuver: Int): Boolean = maneuver in AMAP.indices
}

/**
 * 决定什么时候把下一个转向显示到 HUD、什么时候收回。每次手机的导航信息变了调一次 [update]。
 * 不是线程安全的：只在一个线程上用。
 *
 * - 换了转向（编号、动作、路名有一样变了）先等它稳定 [SETTLE] 毫秒再认，这期间 HUD 保持原样：
 *   手机重算路线、刚连上时会在几十毫秒里连着换几次。
 * - 离路口还远时不显示；进了按车速定的提前距离（[HudGate]）才开始，之后距离每变一次更新一次。
 * - 换到下一个转向时，新的还远就收回，已经够近就直接换成新的（不先清一下再显示，免得闪）。
 * - 到了 0 米就收回，这个转向不再显示：距离在 0 附近来回跳时不会忽隐忽现。
 * - 同一个转向的距离突然变大很多：当成刚拿到的转向，重新判断。
 * - 导航结束、关了 HUD 开关、手机发了不认识的动作：马上收回。
 * - 开了「全程常驻」：不看提前距离，到了 0 米也不收回，等下一个转向稳定了直接换过去。
 */
class HudFeed(private val out: Out) {
    interface Out {
        fun turn(maneuver: Int, distance: Int, road: String)
        /** [why] 是为什么收回，记日志用。 */
        fun clear(why: String)
    }

    private val gate = HudGate()
    // 认下来的转向，没有时 step 是 -1
    private var step = -1
    private var maneuver = -1
    private var road = ""
    // 正在等它稳定的转向，和从什么时候开始等的（0 是没在等）
    private var nextStep = -1
    private var nextManeuver = -1
    private var nextRoad = ""
    private var since = 0L
    private var distance = -1
    // 这个转向已经到过 0 米了
    private var passed = false
    private var shown = false
    private var sentDistance = -1

    /**
     * [active] 是在导航而且 HUD 开关开着；[step] 是当前这个转向在路线里的编号；[distance] 还不知道时是 -1；
     * [speed] 是车速（km/h）；[lead] 是四档车速各自的提前距离（米）；[now] 是开机以来的毫秒数；
     * [always] 是全程常驻。返回还要等多少毫秒才能认下这个转向，到时候要再调一次；不用等是 0。
     */
    fun update(active: Boolean, step: Int, maneuver: Int, distance: Int, road: String, speed: Int, lead: IntArray, now: Long, always: Boolean = false): Long {
        if (!active) {
            stop("没在导航或者开关关了")
            return 0
        }
        gate.pace(speed, now)
        if (!Turns.known(maneuver)) {
            stop("不认识的动作")
            return 0
        }
        if (step != this.step || maneuver != this.maneuver || road != this.road) {
            if (since == 0L || step != nextStep || maneuver != nextManeuver || road != nextRoad) {
                nextStep = step
                nextManeuver = maneuver
                nextRoad = road
                since = now
            }
            val left = since + SETTLE - now
            if (left > 0) return left
            // 只是动作或路名改了、编号没变，还是同一个转向：显示着的不收回
            if (step != this.step) afresh()
            this.step = step
            this.maneuver = maneuver
            this.road = road
            sentDistance = -1
        }
        since = 0
        // 距离还没到：等它，先不动。当成 0 的话会以为到路口了
        if (distance < 0) return 0
        if (this.distance >= 0 && distance - this.distance > maxOf(JUMP, this.distance / 4)) afresh()
        this.distance = distance
        if (distance == 0) passed = true
        if (passed && !always) {
            hide("到路口了")
        } else if (!always && !gate.show(distance, speed, lead)) {
            hide("转向还远")
        } else if (distance == 0 && sentDistance < 0) {
            // 只有常驻时会到这里：刚换的转向一上来就是 0 米，多半是真距离还没到，先不动
        } else if (!shown || distance != sentDistance) {
            shown = true
            sentDistance = distance
            out.turn(maneuver, distance, road)
        }
        return 0
    }

    /** 导航结束或者投屏断了。 */
    fun stop(why: String) {
        step = -1
        maneuver = -1
        since = 0
        afresh()
        hide(why)
    }

    /** 当成刚拿到的转向，从头判断。 */
    private fun afresh() {
        distance = -1
        passed = false
        gate.next()
    }

    private fun hide(why: String) {
        if (!shown) return
        shown = false
        out.clear(why)
    }

    companion object {
        /** 新的转向要保持不变这么多毫秒才认。 */
        const val SETTLE = 500L
        /** 距离一次变大超过这么多米（离得远时按四分之一算）才算突然变大。 */
        private const val JUMP = 50
    }
}
