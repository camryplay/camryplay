package com.camry.play

import android.location.Location

/**
 * 从 GPS 定位和车机的陀螺仪得出车头方向，给仪表的指南针用。不是线程安全的：只在一个线程上用。
 *
 * - 车没在走就保持原来的方向：停着时 GPS 给的方向是乱的。
 * - 定位 1 秒才一次，中间由陀螺仪补上（1 秒 10 次），指针一格一格走。没有陀螺仪时只靠定位，照样能用。
 * - 定位的方向在转弯时慢半拍，拿来校正指针会往回跳：转弯时只信陀螺仪，走直了才用定位校正。
 * - 定位里带方向就用它；不带（车机的 GPS 时有时无）就用前后两个相隔够远的位置算。
 */
class Heading {
    /** 正北 0，顺时针，不到 360；还不知道是 -1。 */
    var dir = -1f; private set
    private var sector = -1
    private var from: Location? = null
    private var turned = 0f       // 上次定位以后陀螺仪转过的度数
    private var straight = CALM   // 连续几次定位之间没有转弯

    /** 来了一次定位。[speed] 是车速（km/h），取不到是 -1。返回仪表上的指针要不要动。 */
    fun fix(l: Location, speed: Int): Boolean {
        straight = if (Math.abs(turned) > TURNING) 0 else straight + 1
        turned = 0f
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
        if (dir >= 0 && straight < CALM) return false
        return point(d)
    }

    /** 陀螺仪来了一次：[rate] 是每秒往右转多少度，[ms] 是离上一次多久。返回仪表上的指针要不要动。 */
    fun gyro(rate: Float, ms: Int, speed: Int): Boolean {
        if (dir < 0 || speed == 0) return false          // 停着时不累加，免得零点偏差让指针慢慢漂
        val d = rate * ms.coerceIn(0, 500) / 1000f
        turned += d
        return point(dir + d)
    }

    private fun point(d: Float): Boolean {
        dir = ((d % 360f) + 360f) % 360f
        // 多过一点才换格，免得在两格的交界上来回跳
        if (sector >= 0) {
            val off = Math.abs(dir - sector * SECTOR)
            if (Math.min(off, 360f - off) < SECTOR / 2 + 1f) return false
        }
        sector = (dir / SECTOR + 0.5f).toInt() % 32
        return true
    }

    fun reset() {
        dir = -1f
        sector = -1
        from = null
        turned = 0f
        straight = CALM
    }

    private companion object {
        /** 仪表把一圈分成 32 格。 */
        const val SECTOR = 11.25f
        const val MOVING = 5
        const val APART = 5f
        const val TURNING = 3f
        const val CALM = 2
        const val STALE = 15_000_000_000L
    }
}
