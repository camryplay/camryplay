package com.camry.play.ui

import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.camry.play.BuildConfig
import com.camry.play.Car
import com.camry.play.FlowPage
import com.camry.play.Link
import com.camry.play.MainActivity
import com.camry.play.Meter
import com.camry.play.Prefs
import com.camry.play.R
import com.camry.play.Session

// ---------------------------------------------------------------- 连接

fun connectPage(a: MainActivity): Page {
    val c = Theme.c
    val body = a.col()
    val sub = body.add(a.label("", 22, c.mu))
    val hero = a.row(gravity = Gravity.BOTTOM)
    val title = hero.add(a.label("", 104, weight = 500), 0, WRAP, 1f)
    title.letterSpacing = -0.02f
    val right = a.col(6, Gravity.END)
    val rLabel = right.add(a.label("", 20, c.mu))
    val rv = a.row(8, Gravity.BOTTOM)
    val rValue = rv.add(a.label("", 64, weight = 500))
    rv.add(a.label("秒", 26, c.mu), mb = 6)
    right.add(rv)
    val rNote = right.add(a.label("", 20, c.ok))
    hero.add(right, mb = 8)
    body.add(hero, MATCH, WRAP, mt = 10)
    body.add(Timeline(a), MATCH, WRAP, mt = 44)
    val extra = body.add(FrameLayout(a), MATCH, WRAP)
    body.space()
    // 底部这一排按钮只用右端：屏幕底部中间是车机底栏的拉手，下面不放按钮。左端是版本号。
    // 不能设成靠右对齐：中间有撑开的空白时，Android 7 会少算间隔，整排往右偏，按钮被切掉一截。
    val bottom = body.add(a.row(12), MATCH, 68)

    var armed = false
    val disarm = Runnable {
        armed = false
        if (body.isAttachedToWindow) a.show(a.page)
    }
    val tick = object : Runnable {
        override fun run() {
            if (Session.state != Session.CONNECTING) return
            rValue.text = seconds((SystemClock.uptimeMillis() - Session.startedAt).toInt())
            body.postDelayed(this, 100)
        }
    }

    fun refresh() {
        val s = Session
        val known = Session.total(s.prev) > 0
        // 手机名放后面：连接中途才知道真名，放前面换名字时整行会跳
        sub.text = if (s.state == Session.IDLE) "无线 CarPlay" else "无线 CarPlay · " + s.phone
        title.text = TITLES[s.state]
        extra.removeAllViews()
        bottom.removeAllViews()
        bottom.add(a.label("CamryPlay ${BuildConfig.VERSION_NAME}", 20, c.mu))
        bottom.space()
        rNote.visibility = View.GONE
        right.visibility = View.VISIBLE
        body.removeCallbacks(tick)
        when (s.state) {
            Session.IDLE -> {
                rLabel.text = "上次用时"
                rValue.text = seconds(Session.total(s.prev))
                if (!known) right.visibility = View.GONE
                extra.put(a.label("打开手机蓝牙并靠近车机，会自动连接", 22, c.mu), WRAP, WRAP, mt = 28)
                bottom.add(a.btn("连接", 0, Btn.PRI) { Link.retry() }, WRAP, 64).setPadding(a.dp(44), 0, a.dp(44), 0)
            }
            Session.CONNECTING -> {
                rLabel.text = "已用时"
                tick.run()
                if (s.hint.isNotEmpty()) extra.put(a.label(s.hint, 24, c.tx, 500), WRAP, WRAP, mt = 28)
                bottom.add(a.btn("取消") { Link.cancel() }, WRAP, 64).setPadding(a.dp(36), 0, a.dp(36), 0)
            }
            Session.FAILED -> {
                right.visibility = View.GONE
                val e = a.col(4)
                val r = a.row(10)
                r.add(a.icon(R.drawable.ic_warn, c.bad), 24, 24)
                r.add(a.label(s.error, 24, c.bad, 500))
                e.add(r)
                e.add(a.label(s.hint, 20, c.mu), ml = 34)
                extra.put(e, WRAP, WRAP, mt = 24)
                bottom.add(a.btn("查看日志", R.drawable.ic_log) { a.show(MainActivity.LOG_PAGE) }, WRAP, 64)
                bottom.add(a.btn("重试", 0, Btn.PRI) { Link.retry() }, WRAP, 64).setPadding(a.dp(44), 0, a.dp(44), 0)
            }
            else -> {
                rLabel.text = "连接用时"
                rValue.text = seconds(Session.total(s.ms))
                val by = Session.total(s.ms) - Session.total(s.prev)
                if (known && (by >= 5 || by <= -5)) {
                    rNote.visibility = View.VISIBLE
                    rNote.text = (if (by < 0) "比上次快 " else "比上次慢 ") + seconds(if (by < 0) -by else by) + " 秒"
                    rNote.setTextColor(if (by < 0) c.ok else c.warn)
                }
                // 断开是唯一的危险操作：点第一次变成确认，3 秒不点复原。
                if (armed) bottom.add(a.label("3 秒后自动取消", 20, c.mu), mr = 4)
                bottom.add(a.btn(if (armed) "确认断开" else "断开连接", R.drawable.ic_power, if (armed) Btn.DANGER_ON else Btn.DANGER) {
                    body.removeCallbacks(disarm)
                    if (armed) {
                        armed = false
                        Link.disconnect()
                    } else {
                        armed = true
                        refresh()
                        body.postDelayed(disarm, 3000)
                    }
                }, WRAP, 64)
            }
        }
    }

    val onSession = Runnable { refresh() }
    body.whileAttached({ Session.listen(onSession); refresh() }, { Session.unlisten(onSession); body.removeCallbacks(tick); body.removeCallbacks(disarm) })

    val two = a.row(10)
    two.add(a.btn("切换手机", R.drawable.ic_phone) { a.openOverlay(::phonesSheet) }, WRAP, 56)
    two.add(a.btn("配对新手机", R.drawable.ic_plus) { FlowPage.bluetooth() }, WRAP, 56)
    return Page(body, two)
}

private val TITLES = arrayOf("未连接", "连接中", "已连接", "连接失败")

// ---------------------------------------------------------------- 设置

private val LOOKS = arrayOf("自动", "白天", "黑夜")

/** 界面大小的三个按钮，存的数字见 [Prefs.UI_SIZE]。 */
internal fun MainActivity.sizeChoice(itemW: Int = 0) =
    Segmented(this, arrayOf("小", "中", "大"), (Prefs[Prefs.UI_SIZE] - 1).coerceIn(0, 2), itemW) { Prefs[Prefs.UI_SIZE] = it + 1 }

fun commonPage(a: MainActivity): Page = Page(a.col().apply {
    setting("外观", "本应用界面，自动时跟随车灯", a.choice(Prefs.APPEARANCE, LOOKS), true)
    setting("CarPlay 外观", "投屏画面，自动时跟随车灯", a.choice(Prefs.CAR_LOOK, LOOKS))
    setting("界面大小", "重新连接后生效", a.sizeChoice())
    setting("HUD 转向提示", "转向信息显示到 HUD 和仪表", a.toggle(Prefs.HUD))
    setting("方向盘切歌", "左右键切换上一首、下一首", a.toggle(Prefs.WHEEL))
    setting("自动连接", "发现上次的手机时自动连接", a.toggle(Prefs.AUTO_CONNECT))
})

fun displayPage(a: MainActivity): Page = Page(a.col().apply {
    setting("外观", "本应用界面，自动时跟随车灯", a.choice(Prefs.APPEARANCE, LOOKS), true)
    setting("CarPlay 外观", "投屏画面，自动时跟随车灯", a.choice(Prefs.CAR_LOOK, LOOKS))
    setting("界面大小", "图标和文字的大小，重新连接后生效", a.sizeChoice())
    setting("帧率", "60 更流畅，30 更省资源，重新连接后生效", a.choice(Prefs.FPS, arrayOf("30", "60")))
    setting("程序坞", "CarPlay 里放常用图标的那一条，重新连接后生效", a.choice(Prefs.DOCK, arrayOf("左侧", "底部")))
    setting("分辨率", "投屏画面的像素尺寸", a.label("1280 × 720", 24, Theme.c.mu))
})

fun naviPage(a: MainActivity): Page = Page(a.col().apply {
    val c = Theme.c
    val h = 72
    setting("HUD 转向提示", "车机自带地图导航时不接管", a.toggle(Prefs.HUD), true, h)
    setting("全程常驻", "导航时一直显示下一个转向，不看下面的提前距离", a.toggle(Prefs.HUD_ALWAYS), h = h)
    setting("屏蔽车机导航", "投屏时拦下高德、腾讯发往仪表和 HUD 的信息，断开后恢复", a.toggle(Prefs.PHONE_NAVI), h = h)
    setting("仪表指南针", "手机导航时跟着车头方向转", a.toggle(Prefs.COMPASS), h = h)
    line()
    add(a.row().apply { add(a.caption("提前距离", "按车速（km/h）分四档，越快越早提示")) }, MATCH, h)
    val now = if (Car.speed < 0) -1 else if (Car.speed < 40) 0 else if (Car.speed < 80) 1 else if (Car.speed < 120) 2 else 3
    for (i in BANDS.indices) {
        line()
        val r = a.row(20)
        r.add(a.label(BANDS[i], 24), 124, WRAP)
        if (i == now) r.add(a.label("当前 ${Car.speed} km/h", 20, c.selTx, 600))
        r.space()
        val p = Prefs.LEAD[i]
        r.add(Stepper(a, Prefs[p], "米", 50, 2000, 50) { Prefs[p] = it })
        add(r, MATCH, 64)
    }
    setting("默认车速", "取不到车速时使用，单位 km/h", a.choice(Prefs.SPEED, arrayOf("慢 30", "中 60", "快 100")), h = h)
})

private val BANDS = arrayOf("40 以下", "40 – 80", "80 – 120", "120 以上")

fun mediaPage(a: MainActivity): Page = Page(a.col().apply {
    val h = 72
    setting("仪表曲目", "歌名和歌手显示到仪表", a.toggle(Prefs.METER_TRACK), true, h)
    setting("仪表音源名", "投屏时显示 CarPlay，第三行显示专辑，断开后还原", a.toggle(Prefs.METER_NAME), h = h)
    setting("仪表图标", "仪表自带的 0 到 ${Meter.ICONS} 号，要先打开仪表音源名",
        Stepper(a, Prefs[Prefs.METER_ICON], "", 0, Meter.ICONS, 1) { Prefs[Prefs.METER_ICON] = it }, h = h)
    setting("仪表歌词", "音乐软件开着车载歌词时显示歌词，关着只显示歌名", a.toggle(Prefs.METER_LYRICS), h = h)
    setting("播报降音", "播报时车机压低音乐，关着是直混；和原厂「导航混音」是同一项", a.toggle(Prefs.DUCK), h = h)
    setting("方向盘切歌", "左右键切换上一首、下一首", a.toggle(Prefs.WHEEL), h = h)
    setting("双击暂停", "连按两下上一首，暂停或继续；单击上一首会慢 0.4 秒", a.toggle(Prefs.DOUBLE_PAUSE), h = h)
    setting("语音键", "方向盘语音键唤起的助手", a.choice(Prefs.VOICE_KEY, arrayOf("Siri", "车机语音")), h = h)
    setting("禁用腾讯语音", "省处理器，车机语音不能用；卸载本应用前先关掉", a.toggle(Prefs.NO_SPEECH), h = h)
    setting("禁用爱趣听", "省处理器，车机自带音乐不能用；卸载本应用前先关掉", a.toggle(Prefs.NO_FLOW), h = h)
})

fun basePage(a: MainActivity): Page = Page(a.col().apply {
    val h = 72
    setting("开机自启", "车机上电后自动打开", a.toggle(Prefs.AUTO_START), true, h)
    setting("自动连接", "发现上次的手机时自动连接", a.toggle(Prefs.AUTO_CONNECT), h = h)
    setting("自动打开", "仪表或 MODE 键切到爱趣听时，打开 CamryPlay", a.toggle(Prefs.AUTO_OPEN), h = h)
    setting("拦截 MODE", "CamryPlay 在前台或投屏时，方向盘 MODE 键不切音源", a.toggle(Prefs.BLOCK_MODE), h = h)
    setting("断开蓝牙", "投屏时手机蓝牙连回来就断开，默认关", a.toggle(Prefs.STAY_CUT), h = h)
    setting("开机打开 adb", "调试用，上电后 USB 口连电脑，不能接 U 盘；要开着开机自启", a.toggle(Prefs.BOOT_ADB), h = h)
    setting("屏蔽 4G 激活页", "上电后不弹「请激活4G流量」和微信实名页，要开着开机自启；卸载本应用前先关掉", a.toggle(Prefs.NO_SIM_PAGE), h = h)
    setting("顶栏", "显示车机顶部状态栏，默认关", a.toggle(Prefs.TOP_BAR), h = h)
    setting("底栏", "显示车机底部的悬浮快捷条，默认关", a.toggle(Prefs.BOTTOM_BAR), h = h)
    setting("热点频段", "5 GHz 更快，重新连接后生效", a.choice(Prefs.BAND, arrayOf("5 GHz", "2.4 GHz")), h = h)
    setting("版本", "CamryPlay", a.label(BuildConfig.VERSION_NAME, 24, Theme.c.mu), h = h)
})

/** 两列等宽的格子，每格一个 View。 */
fun MainActivity.grid(columns: Int, gap: Int, cellH: Int, cells: List<View>): LinearLayout {
    val g = col(gap)
    var i = 0
    while (i < cells.size) {
        val r = row(gap)
        for (k in 0 until columns) {
            if (i + k < cells.size) r.add(cells[i + k], 0, MATCH, 1f) else r.add(View(this), 0, 0, 1f)
        }
        g.add(r, MATCH, cellH)
        i += columns
    }
    return g
}
