package com.camry.play

/**
 * 车辆侧：昼夜、车速、HUD、仪表、方控。只在主线程读写。
 * 车辆集成还没有接上：状态都是默认值，发送都返回「未接入」。
 */
object Car {
    /** 车灯是否开着（黑夜）。 */
    var night = false
        set(v) {
            if (field == v) return
            field = v
            onNight?.run()
        }
    var onNight: Runnable? = null

    /** 当前车速（km/h）；取不到是 -1。 */
    var speed = -1

    /** 最近一次方向盘按键：0 上一首、1 下一首、2 播放暂停；没有是 -1。 */
    var key = -1
    var keyAt = 0L
    var onKey: Runnable? = null

    /** 正在播放的曲目；没有时歌名是空的。 */
    var title = ""
    var artist = ""
    var album = ""

    val TURNS = arrayOf("左转", "右转", "直行", "掉头", "环岛", "到达")
    const val ROUNDABOUT = 4

    /**
     * 把一个转向显示到 HUD 和仪表。成功返回 null，失败返回原因。
     * 环岛必须带非 0 的出口序号，否则 HUD 只画普通箭头；调试页固定发 1。
     */
    fun sendTurn(turn: Int, distance: Int, road: String, exit: Int): String? {
        Logs.warn("HUD 没发出去：仪表服务还没有接上（${TURNS[turn]} $distance 米 $road）")
        return "仪表服务还没有接上"
    }

    fun clearTurn(): String? = "仪表服务还没有接上"

    /** 把曲目显示到仪表。成功返回 null，失败返回原因。 */
    fun sendTrack(title: String, artist: String, album: String): String? {
        Logs.warn("曲目没发出去：仪表服务还没有接上（$title · $artist）")
        return "仪表服务还没有接上"
    }
}
