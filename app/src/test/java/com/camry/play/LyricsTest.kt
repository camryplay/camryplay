package com.camry.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 车载歌词。前两个用例是台架上 QQ 音乐实际发来的顺序。 */
class LyricsTest {
    private val l = Lyrics()

    @Test
    fun theFirstLineIsRecognisedAndTheRealAlbumKept() {
        assertFalse(l.track("桃花庵", "音阙诗听/封茗囧菌", "听", 182_000))
        assertTrue(l.track("酒醒后月下听禅", "桃花庵", "音阙诗听/封茗囧菌", 182_000))
        assertTrue(l.track("花间长眠一整晚", "桃花庵", "音阙诗听/封茗囧菌", 182_000))
        assertEquals("音阙诗听/封茗囧菌", l.artist); assertEquals("听", l.album)
        // 下一首
        assertFalse(l.track("It's You", "蔡徐坤", "1", 225_000))
        assertTrue(l.track("词：蔡徐坤", "It's You", "蔡徐坤", 225_000))
        assertEquals("蔡徐坤", l.artist); assertEquals("1", l.album)
    }

    @Test
    fun anAlbumNamedAfterTheSongAndAPauseBothWork() {
        assertFalse(l.track("那么喜欢你", "周笔畅", "那么喜欢你", 237_000))
        assertTrue(l.track("词：陈曦", "那么喜欢你", "周笔畅", 237_000))
        assertEquals("那么喜欢你", l.album)
        assertFalse("暂停时报回正常的", l.track("那么喜欢你", "周笔畅", "那么喜欢你", 237_000))
        assertTrue(l.track("曲：陈曦", "那么喜欢你", "周笔畅", 237_000))
    }

    /** 实车录像：没有专辑的歌，歌词先换上，歌手和专辑晚一点才换。 */
    @Test
    fun fieldsArrivingOneByOneDoNotHideTheRealOnes() {
        l.track("其实你", "yihuik苡慧", "其实你", 210_000)
        assertFalse(l.track("总结", "方大同", "", 200_000))
        l.track("作词: 周耀辉", "方大同", "", 200_000)
        l.track("作词: 周耀辉", "总结", "", 200_000)
        assertTrue(l.track("作词: 周耀辉", "总结", "方大同", 200_000))
        assertEquals("总结", l.song); assertEquals("方大同", l.artist); assertEquals("", l.album)
    }

    /** 台架实测：切回刚听过的歌，歌词比正常的早到。 */
    @Test
    fun openingLinesAreLyricsEvenBeforeTheRealOnes() {
        assertFalse(l.track("小宇", "蓝心羽", "小宇", 240_000))
        assertTrue(l.track("关于你的故事 - 叶炫清", "关于你的故事", "叶炫清", 263_000))
        assertEquals("关于你的故事", l.song); assertEquals("叶炫清", l.artist); assertEquals("", l.album)
        assertFalse(l.track("关于你的故事", "叶炫清", "某专辑", 263_000))
        assertTrue(l.track("词：小波", "关于你的故事", "叶炫清", 263_000))
        assertEquals("某专辑", l.album)
        assertTrue(l.track("作词: 周耀辉", "总结", "方大同", 200_000))
        assertEquals("总结", l.song)
        // 像但不是
        assertFalse(l.track("词不达意", "林忆莲", "呼吸", 250_000))
        assertFalse(l.track("曲终人散", "张宇", "一言难尽", 250_000))
    }

    /** 台架实测：网易云暂停着连上，再开始播放。 */
    @Test
    fun neteaseJoinedWhilePausedKeepsTheSingerInPlace() {
        assertFalse(l.track("作词: 梁博", "梁博/曾经是情侣 (Live)", "我是唱作人 第4期", 403_000, false))
        assertFalse(l.track("作词: 梁博", "梁博", "曾经是情侣 (Live)", 403_000, false))
        assertTrue(l.track("作词 : 梁博", "曾经是情侣 (Live)", "梁博", 403_000))
        assertEquals("曾经是情侣 (Live)", l.song); assertEquals("梁博", l.artist)
        assertFalse(l.track("曾经是情侣 (Live)", "梁博", "我是唱作人 第4期", 403_000))
        assertTrue(l.track("作曲: 梁博", "曾经是情侣 (Live)", "梁博", 403_000))
        assertEquals("我是唱作人 第4期", l.album)
    }

    /** 刚连上：分得清之前不给仪表。返回分清了没有。 */
    private fun joined(title: String, artist: String, album: String, at: Long, playing: Boolean = true, duration: Long = 338_000): Boolean {
        l.track(title, artist, album, duration, playing, at)
        return l.sure
    }

    @Test
    fun joiningALyricWaitsForOneChange() {
        l.join()
        assertFalse(joined("", "", "", 0, false, 0))
        assertFalse(joined("可惜你早已远去", "后来", "刘若英", 0, false))
        assertFalse("暂停多久都不算", joined("可惜你早已远去", "后来", "刘若英", 60_000, false))
        assertFalse(joined("可惜你早已远去", "后来", "刘若英", 61_000))
        assertTrue(joined("后来终于在眼泪中明白", "后来", "刘若英", 66_000))
        assertTrue(l.on); assertEquals("后来", l.song); assertEquals("刘若英", l.artist)
    }

    @Test
    fun joiningAnOrdinarySongShowsItAfterAWhile() {
        l.join()
        for (t in 0..14) assertFalse(joined("后来", "刘若英", "收获", t * 1000L))
        assertTrue(joined("后来", "刘若英", "收获", 15_000))
        assertFalse(l.on)
        // 以后不再等；断开再连又要等
        assertTrue(joined("我们俩", "郭顶", "微微", 16_000, duration = 193_000)); assertFalse(l.on)
        l.join()
        assertFalse(joined("微微", "某人", "某专辑", 17_000))
    }

    /** 台架实测：网易云放着歌断开再连。 */
    @Test
    fun neteaseMovingTheFieldsGivesItAway() {
        l.join()
        assertFalse(joined("委屈时候没有你", "By2", "我知道", 0, false))
        assertFalse(joined("委屈时候没有你", "By2", "我知道", 700))
        assertTrue(joined("委屈时候没有你", "我知道", "By2", 1400))
        assertTrue(l.on); assertEquals("我知道", l.song); assertEquals("By2", l.artist)
    }

    @Test
    fun neteasePassingThroughAMixedStateGivesTheAlbum() {
        l.join()
        assertFalse(joined("其实这份爱没停过", "By2", "我知道", 0, false))
        assertFalse(joined("其实这份爱没停过", "By2", "我知道", 600))
        assertFalse("还没换完", joined("其实这份爱没停过", "By2/我知道", "Twins", 601))
        assertTrue(joined("其实这份爱没停过", "我知道", "By2", 1400))
        assertTrue(l.on); assertEquals("我知道", l.song); assertEquals("By2", l.artist); assertEquals("Twins", l.album)
        assertTrue(joined("下一句", "我知道", "By2", 5000)); assertEquals("Twins", l.album)
        // 暂停着也会这样换
        val p = Lyrics().also { it.join() }
        assertFalse(p.track("委屈时候没有你", "By2/我知道", "Twins", 245_000, false, 0))
        assertTrue(p.track("委屈时候没有你", "我知道", "By2", 245_000, false, 2000))
        assertTrue(p.sure); assertEquals("Twins", p.album)
    }

    @Test
    fun aLyricLongerThanTheWaitIsCorrectedByTheNextOne() {
        l.join()
        joined("长长的前奏", "后来", "刘若英", 0)
        assertTrue(joined("长长的前奏", "后来", "刘若英", 15_000)); assertFalse(l.on)
        assertTrue(joined("第一句", "后来", "刘若英", 20_000)); assertTrue(l.on)
    }

    @Test
    fun theRealFieldsOrANewSongEndTheWait() {
        l.join()
        assertFalse(joined("我笑众人看不穿", "桃花庵", "音阙诗听", 0, false))
        assertTrue(joined("桃花庵", "音阙诗听", "听", 1000)); assertFalse(l.on)
        l.join()
        assertFalse(joined("某句", "某歌", "某人", 2000))
        assertTrue(joined("我们俩", "郭顶", "微微", 3000, duration = 193_000)); assertFalse(l.on)
    }

    @Test
    fun aLateDurationDoesNotMatter() {
        assertFalse(l.track("总结", "方大同", "某专辑", 0))
        assertTrue(l.track("作词: 周耀辉", "总结", "方大同", 200_000))
        assertEquals("某专辑", l.album)
    }

    @Test
    fun joiningInTheMiddleIsNoticedByTheThirdLine() {
        assertFalse(l.track("第一句", "总结", "方大同", 200_000))
        assertFalse(l.track("第二句", "总结", "方大同", 200_000))
        assertFalse("没换句不算", l.track("第二句", "总结", "方大同", 200_000))
        for (line in arrayOf("第三句", "第四句")) {
            assertTrue(l.track(line, "总结", "方大同", 200_000))
            assertEquals("总结", l.song); assertEquals("方大同", l.artist); assertEquals("", l.album)
        }
        // 暂停一下就有真专辑了
        assertFalse(l.track("总结", "方大同", "某专辑", 200_000))
        assertTrue(l.track("第五句", "总结", "方大同", 200_000))
        assertEquals("某专辑", l.album)
    }

    @Test
    fun ordinarySongsAreNeverLyrics() {
        for (i in 1..5) for (repeat in 1..2) assertFalse(l.track("歌$i", "歌手", "专辑", 200_000L + i))
        // 没有歌手、什么都没有
        assertFalse(l.track("直播", "", "", 0)); assertFalse(l.track("下一段", "直播", "", 0))
        assertFalse(l.track("", "", "", 0)); assertFalse(l.track("", "", "", 0))
    }
}
