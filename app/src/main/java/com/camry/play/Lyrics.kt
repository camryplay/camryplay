package com.camry.play

/**
 * 认出音乐软件的「车载歌词」，把歌手和专辑找回来。
 *
 * QQ 音乐开着它时（2026-12-24 台架实测），每首歌开头和暂停时先报一次正常的歌名、歌手、专辑，
 * 约两秒后换成：歌名放歌词，歌手放歌名，专辑放歌手。所以记住正常的那次，后面挪了一格的就是歌词。
 * 几项可能不是一起到的，中间会夹着半新半旧的，所以记最近 [KEEP] 次，不只记上一次；
 * 总时长也可能晚到，不拿它比。
 *
 * 没见过正常的那次（半首歌时才连上；切回刚听过的歌时，歌词偶尔比正常的早到半秒）：
 * 歌名是「歌名 - 歌手」「作词：」这种歌词开头，或者歌手、专辑、总时长都没变、歌名却变了两次，也算。
 * 这时专辑不知道，留空，正常的那次到了就有了。只在播放时这样猜：网易云暂停着连上时，
 * 给的是歌词、歌手、歌名，歌手本来就在歌手里。
 */
internal class Lyrics {
    /** 现在歌名里放的是歌词。 */
    var on = false; private set
    /** 这首歌真正的歌名、歌手、专辑。 */
    var song = ""; private set
    var artist = ""; private set
    var album = ""; private set

    private val songs = Array(KEEP) { "" }
    private val artists = Array(KEEP) { "" }
    private val albums = Array(KEEP) { "" }
    private var last = 0
    private var duration = 0L
    private var changes = 0

    /** 手机每次报曲目都调（播放时每秒一次）。返回 [on]。 */
    fun track(title: String, artist: String, album: String, duration: Long, playing: Boolean = true): Boolean {
        for (n in 0 until KEEP) {
            val i = (last + KEEP - n) % KEEP
            if (songs[i].isNotEmpty() && artists[i].isNotEmpty() && artist == songs[i] && album == artists[i]) {
                return found(songs[i], artists[i], albums[i])
            }
        }
        val same = duration > 0 && duration == this.duration && artist.isNotEmpty() && album.isNotEmpty() &&
            artist == artists[last] && album == albums[last]
        if (!same) changes = 0 else if (title != songs[last]) changes++
        this.duration = duration
        if (changes >= 2 || playing && artist.isNotEmpty() && album.isNotEmpty() && title != songs[last] && opening(title, artist)) {
            keep(artist, album, "")
            return found(artist, album, "")
        }
        if (title != songs[last] || artist != artists[last] || album != albums[last]) keep(title, artist, album)
        on = false
        return false
    }

    /** 歌词的头几句：「歌名 - 歌手」，或者「作词：」「曲:」这样的署名。[song] 是手机放在歌手里的那项。 */
    private fun opening(title: String, song: String): Boolean {
        if (title.length > song.length + 3 && title.startsWith(song) && title.startsWith(" - ", song.length)) return true
        for (c in CREDITS) if (title.startsWith(c)) {
            var i = c.length
            while (i < title.length && title[i] == ' ') i++
            if (i < title.length && (title[i] == '：' || title[i] == ':')) return true
        }
        return false
    }

    private fun found(song: String, artist: String, album: String): Boolean {
        this.song = song
        this.artist = artist
        this.album = album
        changes = 0
        on = true
        return true
    }

    private fun keep(song: String, artist: String, album: String) {
        last = (last + 1) % KEEP
        songs[last] = song
        artists[last] = artist
        albums[last] = album
    }

    private companion object {
        const val KEEP = 4
        val CREDITS = arrayOf("词", "曲", "作词", "作曲", "编曲", "制作人")
    }
}
