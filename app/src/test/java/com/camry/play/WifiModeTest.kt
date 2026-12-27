package com.camry.play

import android.app.Application
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 车机记着的联网方式不是 Wi-Fi 时的提示和修改：那个值用一个假的数代替。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], application = Application::class)
class WifiModeTest {
    private val read = WifiMode.read
    private val write = WifiMode.write
    private var mode = 2
    private var writes = 0

    @Before
    fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        WifiMode.read = { mode }
        WifiMode.write = { mode = it; writes++; true }
    }

    @After
    fun tearDown() {
        WifiMode.read = read
        WifiMode.write = write
    }

    private fun settle(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5000
        while (!done() && System.currentTimeMillis() < until) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(done())
    }

    @Test
    fun onlyReadsAtStart() {
        for (m in intArrayOf(0, 2)) {
            mode = m
            WifiMode.check()
            assertEquals(if (m == 0) "关" else "热点", WifiMode.wrong)
        }
        assertEquals(0, writes)
    }

    @Test
    fun changesWhenTheUserAsks() {
        var told = 0
        WifiMode.onChange = Runnable { told++ }
        WifiMode.check()
        WifiMode.fix()
        settle { WifiMode.wrong.isEmpty() && told == 2 }
        assertEquals(1, mode)
        assertEquals(1, writes)
        WifiMode.onChange = null
    }

    @Test
    fun staysWrongWhenTheWriteFails() {
        WifiMode.check()
        WifiMode.write = { false }
        var told = false
        WifiMode.onChange = Runnable { told = true }
        WifiMode.fix()
        settle { told }
        assertEquals("热点", WifiMode.wrong)
        WifiMode.onChange = null
        WifiMode.write = { mode = it; true }
        WifiMode.fix()
        settle { WifiMode.wrong.isEmpty() }
    }

    @Test
    fun saysNothingWhenItIsWifiOrUnreadable() {
        for (r in listOf<() -> Int>({ 1 }, { -1 }, { throw NoClassDefFoundError() })) {
            WifiMode.read = r
            WifiMode.check()
            assertEquals("", WifiMode.wrong)
        }
    }
}
