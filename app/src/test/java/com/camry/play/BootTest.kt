package com.camry.play

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.ComponentName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 开机自启：收到哪些通知打开、不重复抢、跟着开关走。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], application = Application::class)
class BootTest {
    private val app = RuntimeEnvironment.getApplication()

    private val showing = Boot.showing

    @Before
    fun clear() {
        Prefs.init(app)
        set("openedAt", 0L)
        set("home", false)
        set("realName", false)
        Video.front = false
    }

    @After
    fun restore() {
        Boot.showing = showing
    }

    private fun set(name: String, v: Any) = Boot::class.java.getDeclaredField(name).apply { isAccessible = true }.set(null, v)

    /** 离打开界面已经过了 [ms] 毫秒。 */
    private fun after(ms: Long) = set("openedAt", System.currentTimeMillis() - ms)

    /** 被这个页面盖住以后，有没有回到前台。 */
    private fun returns(page: String, early: Boolean): Boolean {
        Boot.showing = { "u0 jp.pioneer.ceam.home/.screens.screen.$page t29".contains(it) }
        Boot.look(app, early, 0)
        return shadowOf(app).nextStartedActivity != null
    }

    /** 收到这条通知后打开了哪个界面，没打开是 null。 */
    private fun opened(action: String): String? {
        Boot().onReceive(app, Intent(action))
        return shadowOf(app).nextStartedActivity?.component?.className
    }

    /** 清单里登记着、现在会收到这条通知的接收器。 */
    private fun listening(action: String): List<String> =
        app.packageManager.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), 0).map { it.activityInfo.name }

    @Test
    fun opensOncePerPowerOn() {
        val main = MainActivity::class.java.name
        for ((first, second) in listOf(Intent.ACTION_BOOT_COMPLETED to Boot.RESUME, Boot.RESUME to Intent.ACTION_BOOT_COMPLETED)) {
            set("openedAt", 0L)
            assertEquals(main, opened(first))
            after(20_000)
            assertNull("同一次上电，不再抢回来", opened(second))
            after(70_000)
            assertEquals("又上电一次", main, opened(second))
        }
        // 快照恢复后钟表往前跳或者往回拨，都不能当成刚打开过
        after(-5_000)
        assertEquals(main, opened(Boot.RESUME))
        assertNull("别的通知不管", opened("x"))
    }

    @Test
    fun comesBackOnlyFromTheTwoAutomaticCovers() {
        assertEquals(MainActivity::class.java.name, opened(Intent.ACTION_BOOT_COMPLETED))
        assertFalse("别的页面", returns("MM_05_02_04_01", true))
        assertTrue("桌面自己启动", returns("MM_07_02_01", true))
        assertFalse("只回来一次，再出来就是用户按的", returns("MM_07_02_01", true))
        assertFalse("过了那段时间是用户按的", returns("MM_07_02_01", false))
        Video.front = true
        assertFalse("已经在前台", returns("MM_07_02_09", false))
        Video.front = false
        assertTrue("实名认证", returns("MM_07_02_09", false))
        assertFalse("只回来一次", returns("MM_07_02_09", false))
        after(70_000)
        opened(Boot.RESUME)
        assertTrue("下次上电重新算", returns("MM_07_02_09", false))
    }

    /** 上电十几秒后 4G 卡注册上网，运营商的编号变了：界面不能被重建，不然投屏画面就没了。 */
    @Test
    fun screenSurvivesTheSimRegistering() {
        val a = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        val both = ActivityInfo.CONFIG_MCC or ActivityInfo.CONFIG_MNC
        assertEquals(both, a.configChanges and both)
    }

    @Test
    fun followsTheSwitch() {
        val me = listOf(Boot::class.java.name)
        for (a in listOf(Boot.RESUME, Intent.ACTION_BOOT_COMPLETED)) {
            Prefs[Prefs.AUTO_START] = 1
            Boot.sync(app)
            assertEquals(a, me, listening(a))
            Prefs[Prefs.AUTO_START] = 0
            Boot.sync(app)
            assertEquals(a, emptyList<String>(), listening(a))
        }
        Prefs[Prefs.AUTO_START] = 1
        Boot.sync(app)
        assertEquals(me, listening(Boot.RESUME))
    }
}
