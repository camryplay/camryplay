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
 *
 * 刚连上时分不清第一份是正常的还是挪了位的，[sure] 是假，先别拿去显示。能确定的情况：认出了歌词、
 * 报了正常的、换了歌，或者放了 [WAIT_MS] 都没变过（多半没开车载歌词，第一份就是正常的）。
 * 网易云连上后歌词不变，后两项会从「歌手、歌名」或「歌手/歌名、专辑」换成「歌名、歌手」，
 * 正常的歌不会这样，见到就是歌词，后一种还带着真专辑。
 *
 * 还有一种是歌名放歌词，歌手放「歌名 — 歌手」，专辑不动（iPhone 和 vivo 上都见过），拆开就行。
 *
 * 半首歌时重连，QQ 音乐会把进度和歌词退回前面重走，声音却接着放（2026-12-25 台架，三次都这样）：
 * 先报对的进度，一秒左右改口。见到就把 [lost] 设上，这首歌不显示歌词，到下一首才对得回来。
 */
internal class Lyrics {
    /** 现在歌名里放的是歌词。 */
    var on = false; private set
    /** 这首歌真正的歌名、歌手、专辑。 */
    var song = ""; private set
    var artist = ""; private set
    var album = ""; private set

    /** 三项的位置确定没错。[join] 之后先是假。 */
    var sure = true; private set
    // 有凭据，不是等到时间了才当它对
    private var proven = true
    // 连上以后的第一份，和从什么时候开始放的（-1 是没在放）
    private var firstTitle = ""
    private var firstArtist = ""
    private var firstAlbum = ""
    private var firstDuration = 0L
    private var since = -1L

    /** 歌词和声音对不上，这首歌别显示歌词。 */
    var lost = false; private set
    // 连上后头一次报在放的时刻，-1 是还没有；上次报的进度
    private var began = -1L
    private var at = 0L
    // 对不上的是哪首。歌名里可能已经是歌词，那真歌名就在歌手里
    private var lostTitle = ""
    private var lostArtist = ""
    private var lostDuration = 0L

    private val songs = Array(KEEP) { "" }
    private val artists = Array(KEEP) { "" }
    private val albums = Array(KEEP) { "" }
    private var last = 0
    private var duration = 0L
    private var changes = 0
    // 专辑为空、歌手不变只换歌名（原位歌词）时，记住这首歌最初报过的歌名
    private var inPlaceSong = ""
    private var inPlaceArtist = ""
    private var inPlaceDuration = 0L

    /** 手机刚连上。 */
    fun join() {
        sure = false
        proven = false
        firstTitle = ""
        firstDuration = 0
        since = -1
        lost = false
        began = -1
        at = 0
        inPlaceSong = ""
        inPlaceArtist = ""
        inPlaceDuration = 0
    }

    /** 手机每次报曲目都调（播放时每秒一次）。[now] 是开机以来的毫秒数，[elapsed] 是放到哪了。返回 [on]。 */
    fun track(title: String, artist: String, album: String, duration: Long, playing: Boolean = true, now: Long = 0, elapsed: Long = 0): Boolean {
        find(title, artist, album, duration, playing)
        align(title, artist, duration, playing, now, elapsed)
        if (!proven) {
            proven = on || settled(title, duration)
            if (!playing || title.isEmpty()) since = -1 else if (since < 0) since = now
            sure = proven || sure || since >= 0 && now - since >= WAIT_MS
            if (firstTitle.isEmpty()) {
                firstTitle = title
                firstArtist = artist
                firstAlbum = album
            }
            if (firstDuration == 0L) firstDuration = duration
        }
        return on
    }

    /** 看歌词和声音还对不对得上。刚连上时进度往回跳是对不上了；之后再往回跳是换歌、重放，又对上了。 */
    private fun align(title: String, artist: String, duration: Long, playing: Boolean, now: Long, elapsed: Long) {
        if (playing && began < 0) began = now
        val back = at - elapsed >= BACK_MS
        at = elapsed
        if (back) {
            lost = began >= 0 && now - began < JOIN_MS
            lostTitle = title
            lostArtist = artist
            lostDuration = duration
        } else if (lost) {
            // 换歌那一下，进度比歌名先到：歌名跟着变了就是换歌
            val name = if (on) song else title
            if (duration != lostDuration || name != lostTitle && name != lostArtist) lost = false
        }
    }

    /** 和连上时的第一份比：报了正常的，或者换了歌。 */
    private fun settled(title: String, duration: Long): Boolean =
        title.isNotEmpty() && firstTitle.isNotEmpty() && title != firstTitle &&
            (title == firstArtist || title == firstAlbum || firstDuration != 0L && duration != firstDuration)

    private fun find(title: String, artist: String, album: String, duration: Long, playing: Boolean): Boolean {
        val dash = artist.lastIndexOf(DASH)
        if (dash > 0 && dash + DASH.length < artist.length) {
            val name = artist.substring(0, dash)
            val singer = artist.substring(dash + DASH.length)
            this.duration = duration
            if (name != songs[last] || singer != artists[last] || album != albums[last]) keep(name, singer, album)
            return found(name, singer, album)
        }
        for (n in 0 until KEEP) {
            val i = (last + KEEP - n) % KEEP
            if (songs[i].isNotEmpty() && artists[i].isNotEmpty() && artist == songs[i] && album == artists[i]) {
                return found(songs[i], artists[i], albums[i])
            }
        }
        // 专辑为空、歌手不变、时长不变，歌名变了：原位歌词（或歌手里是「歌名 - 歌手」的半角写法）
        if (album.isEmpty() && artist.isNotEmpty() && duration > 0) {
            if (artist != inPlaceArtist || duration != inPlaceDuration) {
                inPlaceSong = title
                inPlaceArtist = artist
                inPlaceDuration = duration
            } else if (title.isNotEmpty() && title != inPlaceSong) {
                this.duration = duration
                val hyphen = singleHyphen(artist)
                if (hyphen > 0) {
                    val name = artist.substring(0, hyphen).trim()
                    val singer = artist.substring(hyphen + HYPHEN.length).trim()
                    if (name.isNotEmpty() && singer.isNotEmpty()) {
                        if (name != songs[last] || singer != artists[last] || albums[last].isNotEmpty()) keep(name, singer, "")
                        return found(name, singer, "")
                    }
                }
                if (inPlaceSong.isNotEmpty()) return found(inPlaceSong, artist, "")
            }
        } else if (album.isNotEmpty()) {
            inPlaceSong = ""
            inPlaceArtist = ""
            inPlaceDuration = 0
        }
        val whole = duration > 0 && duration == this.duration && artist.isNotEmpty() && album.isNotEmpty()
        val same = whole && artist == artists[last] && album == albums[last]
        if (!proven && whole) {
            // 两种都见过时要用带专辑的那种，所以看完一遍再决定
            var swapped = false
            for (i in 0 until KEEP) if (songs[i] == title) {
                if (joins(artists[i], album, artist)) {
                    val real = albums[i]
                    keep(artist, album, real)
                    return found(artist, album, real)
                }
                if (artists[i] == album && albums[i] == artist && album != artist && playing) swapped = true
            }
            if (swapped) {
                keep(artist, album, "")
                return found(artist, album, "")
            }
        }
        if (!same) changes = 0 else if (title != songs[last]) changes++
        this.duration = duration
        if (changes >= (if (proven) 2 else 1) || proven && playing && artist.isNotEmpty() && album.isNotEmpty() && title != songs[last] && opening(title, artist)) {
            keep(artist, album, "")
            return found(artist, album, "")
        }
        if (title != songs[last] || artist != artists[last] || album != albums[last]) keep(title, artist, album)
        on = false
        return false
    }

    /** 恰好出现一次「 - 」且两边都有字时返回分隔位置，否则 -1。 */
    private fun singleHyphen(s: String): Int {
        val i = s.indexOf(HYPHEN)
        return if (i > 0 && i + HYPHEN.length < s.length && s.indexOf(HYPHEN, i + HYPHEN.length) < 0) i else -1
    }

    /** [both] 是不是「[a]/[b]」。 */
    private fun joins(both: String, a: String, b: String): Boolean =
        both.length == a.length + 1 + b.length && both.startsWith(a) && both[a.length] == '/' && both.endsWith(b)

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
        const val KEEP = 8
        const val DASH = " — "
        const val HYPHEN = " - "
        const val WAIT_MS = 15_000L
        const val BACK_MS = 1500L
        const val JOIN_MS = 5000L
        val CREDITS = arrayOf("词", "曲", "作词", "作曲", "编曲", "制作人")
    }
}
