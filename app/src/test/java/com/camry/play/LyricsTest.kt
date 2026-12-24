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
