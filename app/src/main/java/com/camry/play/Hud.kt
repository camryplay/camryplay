package com.camry.play

/**
 * 手机给的导航动作 → 仪表认的图标编号。
 *
 * 仪表有两套编号，跟车机当前选的地图走：选高德时用高德的图标号加 1000，选腾讯时用腾讯的编号。
 * 只用实车上画对了的那些编号。两套都没有的动作（不转、轮渡、上下匝道、换高速）按直行画。
 * 国内靠右行驶：掉头按左掉头。靠左靠右在腾讯那套里有专门的岔路图标，高德那套按左前右前画。
 *
 * 环岛：仪表只有一种画法（环岛标记加直行箭头），所以进环岛、出环岛、第几个出口都发同一个编号，
 * 高德那套是 1012，腾讯那套是 51，出口序号那一栏不填。
 * 高德的 1011、腾讯的 5 名字上是「进环岛」，实车上只画普通箭头，不用。
 */
object Turns {
    // 下标是手机的动作编号（0–53）。
    private val AMAP = byteArrayOf(
        9, 2, 3, 9, 8, 9, 12, 12, 9, 9,             // 0 不转 1 左 2 右 3 直行 4 掉头 5 沿路 6 进环岛 7 出环岛 8 下匝道 9 上匝道
        15, 9, 15, 4, 5, 9, 9, 9, 8, 8,             // 10 到终点 11 出发 12 到达 13 靠左 14 靠右 15–17 轮渡 18 出发掉头 19 环岛掉头
        2, 3, 4, 5, 15, 15, 8, 15,                  // 20/21 路尽头左右 22/23 高速出口左右 24/25 到达在左右 26 掉头 27 到达
        12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12,   // 28–46 环岛第 n 个出口
        6, 7, 4, 5, 9, 4, 5,                        // 47/48 左后右后 49/50 左前右前 51 换高速 52/53 换高速靠左靠右
    )
    private val TENCENT = byteArrayOf(
        1, 2, 3, 1, 4, 1, 51, 51, 1, 1,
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
 * - 离路口还远时不显示；进了按车速定的提前距离（[HudGate]）才开始，之后距离每变一次更新一次。
 * - 换到下一个转向时，新的还远就收回，已经够近就直接换成新的（不先清一下再显示，免得闪）。
 * - 导航结束、关了 HUD 开关、手机发了不认识的动作：收回。
 */
class HudFeed(private val out: Out) {
    interface Out {
        fun turn(maneuver: Int, distance: Int, road: String)
        fun clear()
    }

    private val gate = HudGate()
    private var step = -1
    private var shown = false
    private var sentManeuver = -1
    private var sentDistance = -1
    private var sentRoad = ""

    /**
     * [active] 是在导航而且 HUD 开关开着；[step] 是当前这个转向在路线里的编号，用来认出「换了一个转向」；
     * [speed] 是车速（km/h）；[lead] 是四档车速各自的提前距离（米）。
     */
    fun update(active: Boolean, step: Int, maneuver: Int, distance: Int, road: String, speed: Int, lead: IntArray) {
        if (!active || !Turns.known(maneuver)) {
            stop()
            return
        }
        if (step != this.step) {
            this.step = step
            gate.next()
        }
        if (!gate.show(distance, speed, lead)) {
            hide()
            return
        }
        if (shown && maneuver == sentManeuver && distance == sentDistance && road == sentRoad) return
        shown = true
        sentManeuver = maneuver
        sentDistance = distance
        sentRoad = road
        out.turn(maneuver, distance, road)
    }

    /** 导航结束或者投屏断了。 */
    fun stop() {
        step = -1
        gate.next()
        hide()
    }

    private fun hide() {
        if (!shown) return
        shown = false
        sentManeuver = -1
        out.clear()
    }
}
