package com.camry.play

import android.location.Location

/**
 * 从 GPS 定位得出车头方向，给仪表的指南针用。不是线程安全的：只在一个线程上用。
 *
 * - 车没在走就保持原来的方向：停着时 GPS 给的方向是乱的。
 * - 定位里带方向就用它；不带（车机的 GPS 时有时无）就用前后两个相隔够远的位置算。
 */
class Heading {
    /** 正北 0，顺时针，不到 360；还不知道是 -1。 */
    var dir = -1f; private set
    private var sector = -1
    private var from: Location? = null

    /** 来了一次定位。[speed] 是车速（km/h），取不到是 -1。返回仪表上的指针要不要动。 */
    fun fix(l: Location, speed: Int): Boolean {
        val moving = if (speed >= 0) speed >= MOVING else !l.hasSpeed() || l.speed * 3.6f >= MOVING
        if (!moving) {
            from = null
            return false
        }
        val d: Float
        if (l.hasBearing()) {
            from = l
            d = l.bearing
        } else {
            val f = from
            if (f == null || l.elapsedRealtimeNanos - f.elapsedRealtimeNanos > STALE) {
                from = l
                return false
            }
            if (f.distanceTo(l) < APART) return false
            from = l
            d = f.bearingTo(l)                // -180 到 180
        }
        dir = ((d % 360f) + 360f) % 360f
        val s = (dir / SECTOR + 0.5f).toInt() % 32
        if (s == sector) return false
        sector = s
        return true
    }

    fun reset() {
        dir = -1f
        sector = -1
        from = null
    }

    private companion object {
        /** 仪表把一圈分成 32 格。 */
        const val SECTOR = 11.25f
        const val MOVING = 5
        const val APART = 5f
        const val STALE = 15_000_000_000L
    }
}
