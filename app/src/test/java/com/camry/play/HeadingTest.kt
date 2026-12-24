package com.camry.play

import android.content.Context
import android.location.Location
import android.location.LocationManager
import jp.pioneer.ceam.MeterService.MeterServiceController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 仪表指南针：从定位得出方向，以及只在导航期间收 GPS、发给仪表。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class HeadingTest {
    private fun at(sec: Int, lat: Double = 23.0, lon: Double = 113.0, bearing: Float? = null) = Location("gps").apply {
        latitude = lat
        longitude = lon
        accuracy = 5f
        time = sec * 1000L
        elapsedRealtimeNanos = sec * 1_000_000_000L
        if (bearing != null) this.bearing = bearing
    }

    @Test
    fun usesTheBearingOnlyWhileMoving() {
        val h = Heading()
        assertFalse("停着时的方向不可信", h.fix(at(1, bearing = 200f), 0))
        assertEquals(-1f, h.dir)
        assertTrue(h.fix(at(2, bearing = 90f), 40))
        assertEquals(90f, h.dir)
        assertFalse("还在同一格", h.fix(at(3, bearing = 93f), 40))
        assertTrue(h.fix(at(4, bearing = 100f), 40))
        assertFalse(h.fix(at(5, bearing = 0f), 0))
        assertEquals("停下保持原来的", 100f, h.dir)
        // 正北两边是同一格
        assertTrue(h.fix(at(6, bearing = 358f), 40))
        assertFalse(h.fix(at(7, bearing = 2f), 40))
        h.reset()
        assertEquals(-1f, h.dir)
        assertTrue(h.fix(at(8, bearing = 2f), 40))
    }

    @Test
    fun worksItOutFromTwoPlaces() {
        val h = Heading()
        assertFalse(h.fix(at(1), 20))
        assertFalse("才挪了一米多", h.fix(at(2, lon = 112.99999), 20))
        assertTrue(h.fix(at(3, lon = 112.9999), 20))
        assertEquals("往西", 270f, h.dir, 1f)
        // 隔太久的不拿来算
        assertFalse(h.fix(at(30, lat = 23.01, lon = 112.9999), 20))
        assertTrue(h.fix(at(31, lat = 23.0101, lon = 112.9999), 20))
        assertEquals("往北", 0f, h.dir, 1f)
    }

    private fun meter(what: String): String {
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end) {
            synchronized(MeterServiceController.seen) {
                val s = MeterServiceController.seen
                if (s.isNotEmpty()) return s.removeAt(0)
            }
            Thread.sleep(5)
        }
        throw AssertionError("没等到：$what")
    }

    @Test
    fun meterFollowsTheCarOnlyWhileGuiding() {
        val app = RuntimeEnvironment.getApplication()
        val service = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gps = shadowOf(service)
        fun listening(want: Boolean) {
            val end = System.currentTimeMillis() + 5000
            while (gps.getRequestLocationUpdateListeners().isNotEmpty() != want && System.currentTimeMillis() < end) Thread.sleep(5)
            assertEquals(want, gps.getRequestLocationUpdateListeners().isNotEmpty())
        }
        gps.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        Car.clearTurn(null)
        meter("接好类库")
        // Car 是单例，别的测试先跑过的话它拿的是那个测试的定位服务
        Car::class.java.getDeclaredField("locations").run { isAccessible = true; set(Car, service) }
        listening(false)
        Car.compass(true)
        listening(true)
        val was = Car.speed
        Car.speed = 40
        gps.simulateLocation(at(10, bearing = 90f))
        assertTrue(meter("没有箭头时只发方向").let { it.startsWith("navi state=2") && it.endsWith("draw=2 head=90.0") })
        Car.turn(1, 350, "人民路")
        assertTrue(meter("箭头带着方向").let { it.startsWith("navi state=1") && it.endsWith("head=90.0") })
        gps.simulateLocation(at(12, bearing = 180f))
        assertTrue(meter("拐弯").let { it.contains("dist=350") && it.endsWith("head=180.0") })
        Car.clear("测试")
        assertTrue(meter("收回箭头，方向还在").endsWith("draw=2 head=180.0"))
        Car.compass(false)
        assertTrue(meter("结束").endsWith("draw=0 head=0.0"))
        listening(false)
        Car.speed = was
    }
}
