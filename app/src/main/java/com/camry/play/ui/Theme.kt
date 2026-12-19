package com.camry.play.ui

/** 一套颜色。界面只用纯色，没有渐变、模糊和阴影。 */
class Palette(
    val bg: Int, val ctl: Int, val ctl2: Int, val ln: Int, val off: Int, val tx: Int, val mu: Int,
    val ac: Int, val acTx: Int, val sel: Int, val selTx: Int, val ok: Int, val warn: Int, val bad: Int, val badTx: Int,
    val scrim: Int, val veil: Int, val pop: Int, val press: Int,
)

object Theme {
    private fun c(v: Long) = v.toInt()

    val day = Palette(
        bg = c(0xFFF4F4F5), ctl = c(0xFFE4E5E8), ctl2 = c(0xFFE4E5E8), ln = c(0xFFDADBDF), off = c(0xFFBFC2C7),
        tx = c(0xFF15171B), mu = c(0xFF5C6066), ac = c(0xFF3160D6), acTx = c(0xFFFFFFFF), sel = c(0xFFD9E3FA),
        selTx = c(0xFF2146AC), ok = c(0xFF0F7D46), warn = c(0xFF935700), bad = c(0xFFC3271D), badTx = c(0xFFFFFFFF),
        scrim = c(0x7315171B), veil = c(0x2E15171B), pop = c(0xFFFFFFFF), press = c(0x1F15171B),
    )
    val night = Palette(
        bg = c(0xFF0E0F10), ctl = c(0xFF212326), ctl2 = c(0xFF2A2D31), ln = c(0xFF292B2F), off = c(0xFF45484D),
        tx = c(0xFFECEDEF), mu = c(0xFF9A9DA3), ac = c(0xFF4D7BEE), acTx = c(0xFFFFFFFF), sel = c(0xFF1D2C55),
        selTx = c(0xFFAAC2FF), ok = c(0xFF42C985), warn = c(0xFFECB04A), bad = c(0xFFFF6359), badTx = c(0xFF0E0F10),
        scrim = c(0x9E000000), veil = c(0x47000000), pop = c(0xFF17191B), press = c(0x29FFFFFF),
    )

    /** 当前这一套。换了以后要重建界面。 */
    var c = day
}
