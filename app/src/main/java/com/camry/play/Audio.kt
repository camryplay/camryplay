package com.camry.play

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import com.camry.play.carplay.AirPlay
import com.camry.play.carplay.Info
import com.camry.play.carplay.Opus
import com.camry.play.carplay.Playout
import java.nio.ByteBuffer

/**
 * 手机送来的声音的播放，和麦克风的上行。
 * 每一路音频一个系统的 AudioTrack：PCM 直接写；Opus 用车机系统的 libopus 解；AAC 用系统的解码器解。
 * [open] 在控制连接的线程上调，[data]、[close] 在那一路自己的线程上调，所以一路之内不用加锁；每包不分配内存。
 * 混音、输出到哪个喇叭都是系统的事。
 *
 * 音质上守三条：
 * 1. 不动声音本身：采样原样交给系统，不调音量（播报降音除外）、不做任何处理；AAC 解码器的动态压缩全部关掉。
 * 2. 不多一次重采样：音乐向手机要和车机输出一样的采样率（[outputRate]）。
 * 3. 不断声：垫底、欠载后补静音、时钟漂移微调，判断都在 [Playout] 里。
 */
object Audio {
    private const val DUCKED = 0.25f

    private val outs = arrayOfNulls<Out>(8)
    private var ducked = false
    private var manager: AudioManager? = null
    private var focused = false
    private val onFocus = AudioManager.OnAudioFocusChangeListener { }

    fun init(context: Context) {
        manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    /** 车机音频输出的采样率：44100 或 48000。问不到按 48000。 */
    fun outputRate(): Int = if (manager?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) == "44100") 44100 else 48000

    fun open(air: AirPlay, id: Int, type: Int, audioType: String, format: Int, input: Boolean, frames: Int): Boolean {
        val codec = Info.codec(format)
        if (codec < 0 || (codec == Info.OPUS && !Opus.ready)) return false
        val o = try {
            Out(type, audioType, format, codec)
        } catch (e: RuntimeException) {
            Logs.warn("这一路声音放不了（类型 $type $audioType）：${e.message}")
            return false
        }
        if (input) o.mic = Mic(air, id, format, frames).also { it.start() }
        synchronized(this) {
            outs[id] = o
            if (o.main && ducked) o.volume(DUCKED)
            if (!focused) {
                // 告诉系统我们要出声了，别的音源（收音机、车机自己的音乐）让一让
                focused = manager?.requestAudioFocus(onFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        }
        Logs.v { "音频开：类型 $type $audioType，${Info.rate(format)} Hz ${Info.channels(format)} 声道，编码 $codec${if (input) "，带麦克风" else ""}" }
        return true
    }

    fun data(id: Int, buf: ByteArray, off: Int, len: Int) {
        outs[id]?.write(buf, off, len)
    }

    fun close(id: Int) {
        val o: Out?
        synchronized(this) {
            o = outs[id]
            outs[id] = null
        }
        o?.release()
        Logs.v { "音频关：$id" }
    }

    /** 导航播报开始和结束：把音乐压低、恢复。 */
    @Synchronized
    fun duck(on: Boolean) {
        ducked = on
        for (o in outs) if (o != null && o.main) o.volume(if (on) DUCKED else 1f)
    }

    /** 会话结束。 */
    @Synchronized
    fun end() {
        ducked = false
        if (focused) manager?.abandonAudioFocus(onFocus)
        focused = false
    }

    private class Out(type: Int, audioType: String, format: Int, private val codec: Int) {
        /** 是不是主声道上的音乐：导航播报时压低的是它。 */
        val main = type == 102 || (type == 100 && (audioType == "media" || audioType == "default" || audioType == "compatibility" || audioType == ""))
        var mic: Mic? = null

        private val track: AudioTrack
        private val playout: Playout
        private val frameBytes: Int
        private val silence: ByteArray
        private var speed: Int
        private var reported = 0
        private var wide = false
        private var opus = 0L
        private var pcm: ShortArray? = null
        private var aac: MediaCodec? = null
        private val info = MediaCodec.BufferInfo()

        init {
            // Opus 不管时钟是多少，一律解成 48000
            val rate = if (codec == Info.OPUS) 48000 else Info.rate(format)
            val channels = Info.channels(format)
            val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val usage = when {
                audioType == "telephony" -> AudioAttributes.USAGE_VOICE_COMMUNICATION
                type == 101 || audioType == "alert" -> AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
                else -> AudioAttributes.USAGE_MEDIA
            }
            val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) throw IllegalStateException("系统不支持 $rate Hz")
            // 垫底：音乐 150 毫秒，提示音 80 毫秒，通话和语音 60 毫秒（要跟手，垫少一点）
            val cushion = rate * (if (audioType == "telephony" || audioType == "speechRecognition") 60 else if (main) 150 else 80) / 1000
            frameBytes = channels * 2
            // 缓冲的容量是垫底的三倍：垫底上面留出两倍的余量给一下子涌过来的包
            track = AudioTrack(
                AudioAttributes.Builder().setUsage(usage).setContentType(if (main) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                maxOf(min, cushion * 3 * frameBytes), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
            )
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw IllegalStateException("系统的播放通道建不起来")
            }
            // 系统要等缓冲填满才开始出声：先把「满」定在垫底那么多，出声以后再放开到整个容量
            track.setBufferSizeInFrames(cushion)
            playout = Playout(rate, cushion)
            silence = ByteArray(minOf(cushion, rate / 50) * frameBytes)
            speed = rate
            try {
                when (codec) {
                    Info.OPUS -> {
                        opus = Opus.decoderNew(48000)
                        if (opus == 0L) throw IllegalStateException("Opus 解码器建不起来")
                        pcm = ShortArray(5760)          // 一个包最长 120 毫秒
                    }
                    Info.AAC -> {
                        val f = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, channels)
                        // 系统的 AAC 解码器默认会按码流里的指示压缩动态、抬升小声：都关掉，解出来是什么就放什么
                        f.setInteger(MediaFormat.KEY_AAC_DRC_HEAVY_COMPRESSION, 0)
                        f.setInteger(MediaFormat.KEY_AAC_DRC_ATTENUATION_FACTOR, 0)
                        f.setInteger(MediaFormat.KEY_AAC_DRC_BOOST_FACTOR, 0)
                        // 解码参数两个字节：AAC-LC、采样率的序号（48000 是 3，44100 是 4）、声道数
                        val index = if (rate == 48000) 3 else 4
                        f.setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf((0x10 or (index shr 1)).toByte(), ((index and 1 shl 7) or (channels shl 3)).toByte())))
                        val c = MediaCodec.createDecoderByType("audio/mp4a-latm")
                        c.configure(f, null, null, 0)
                        c.start()
                        aac = c
                    }
                }
            } catch (e: Exception) {
                track.release()
                throw IllegalStateException(e.message)
            }
            track.play()
        }

        fun volume(v: Float) {
            try {
                track.setVolume(v)
            } catch (e: IllegalStateException) {
            }
        }

        /** 写一包之前：该补静音就补，该微调速率就调。 */
        private fun pace() {
            val head = track.playbackHeadPosition.toLong() and 0xffffffffL
            if (!wide && head > 0) {
                wide = true
                track.setBufferSizeInFrames(track.bufferCapacityInFrames)
            }
            var pad = playout.before(head, track.underrunCount)
            if (playout.gaps != reported) {
                reported = playout.gaps
                // 头几次每次都记，之后每 50 次记一次，免得网络很差时刷屏
                if (reported <= 5 || reported % 50 == 0) Logs.warn("声音断了一下（这一路第 $reported 次），已补回缓冲")
            }
            while (pad > 0) {
                val n = minOf(pad * frameBytes, silence.size)
                val w = track.write(silence, 0, n)
                if (w <= 0) break
                playout.wrote(w / frameBytes)
                pad -= w / frameBytes
            }
            if (playout.speed != speed) {
                speed = playout.speed
                track.playbackRate = speed
                Logs.v { "手机和车机的时钟有偏差，播放速率调到 $speed Hz" }
            }
        }

        fun write(buf: ByteArray, off: Int, len: Int) {
            mic?.heard()
            pace()
            when (codec) {
                Info.PCM -> {
                    // 手机发的是高位在前，系统要低位在前：原地对调
                    var i = off
                    val end = off + (len and 1.inv())
                    while (i < end) {
                        val t = buf[i]
                        buf[i] = buf[i + 1]
                        buf[i + 1] = t
                        i += 2
                    }
                    val w = track.write(buf, off, end - off)
                    if (w > 0) playout.wrote(w / frameBytes)
                }
                Info.OPUS -> {
                    val p = pcm!!
                    val n = Opus.decode(opus, buf, off, len, p)
                    if (n > 0) {
                        val w = track.write(p, 0, n)
                        if (w > 0) playout.wrote(w)
                    }
                }
                else -> decodeAac(buf, off, len)
            }
        }

        private fun decodeAac(buf: ByteArray, off: Int, len: Int) {
            val c = aac ?: return
            try {
                val i = c.dequeueInputBuffer(10000)
                if (i >= 0) {
                    val b = c.getInputBuffer(i)
                    if (b != null && b.capacity() >= len) {
                        b.clear()
                        b.put(buf, off, len)
                        c.queueInputBuffer(i, 0, len, 0, 0)
                    } else {
                        c.queueInputBuffer(i, 0, 0, 0, 0)
                    }
                }
                // 软解很快：等几毫秒把刚塞进去的这一帧取出来，不留到下一包
                var o = c.dequeueOutputBuffer(info, 5000)
                while (o >= 0) {
                    val out = c.getOutputBuffer(o)
                    if (out != null && info.size > 0) {
                        val w = track.write(out, info.size, AudioTrack.WRITE_BLOCKING)
                        if (w > 0) playout.wrote(w / frameBytes)
                    }
                    c.releaseOutputBuffer(o, false)
                    o = c.dequeueOutputBuffer(info, 0)
                }
            } catch (e: IllegalStateException) {
                // 解码器出错：这一包不要了
            }
        }

        fun release() {
            mic?.quit()
            try {
                aac?.release()
            } catch (e: RuntimeException) {
            }
            if (opus != 0L) Opus.decoderFree(opus)
            opus = 0
            try {
                track.release()
            } catch (e: RuntimeException) {
            }
        }
    }
}

/**
 * 一路音频的麦克风上行：录音、按这一路的格式编码、交给投屏发出去。自己一个线程，这一路关了就退出。
 * 手机的声音先到了再开始录；半秒还没到也开始（通话、Siri 一开始手机那头可能没有声音）。
 */
class Mic(private val air: AirPlay, private val id: Int, private val format: Int, private val frames: Int) : Thread("mic") {
    @Volatile
    private var heard = false

    @Volatile
    private var quit = false

    /** 这一路的第一包声音到了。每包都会调，所以只在第一次做事。 */
    fun heard() {
        if (heard) return
        synchronized(this) {
            heard = true
            (this as Object).notifyAll()
        }
    }

    fun quit() {
        synchronized(this) {
            quit = true
            (this as Object).notifyAll()
        }
    }

    override fun run() {
        synchronized(this) {
            if (!heard && !quit) (this as Object).wait(500)
        }
        if (quit) return
        val opus = Info.codec(format) == Info.OPUS
        val clock = Info.rate(format)
        // Opus 固定按 48000 录、20 毫秒一包；PCM 按这一路的采样率录
        val rate = if (opus) 48000 else clock
        val samples = if (opus) 960 else pcmSamples(rate, frames)
        val step = if (opus) clock / 50 else samples
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, samples * 8))
        } catch (e: RuntimeException) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            Logs.warn("麦克风打不开（$rate Hz）")
            return
        }
        // 位率跟着时钟走：16 / 24 / 48 kHz 对应每秒 48 / 64 / 96 千位
        val enc = if (opus) Opus.encoderNew(48000, if (clock == 16000) 48000 else if (clock == 24000) 64000 else 96000) else 0L
        val pcm = ShortArray(samples)
        val out = ByteArray(maxOf(1400, samples * 2))
        try {
            if (opus && enc == 0L) {
                Logs.warn("Opus 编码器建不起来")
                return
            }
            rec.startRecording()
            Logs.v { "麦克风开：$rate Hz，每包 $samples 个采样" }
            while (!quit) {
                var got = 0
                while (got < samples) {
                    val n = rec.read(pcm, got, samples - got)
                    if (n <= 0) return
                    got += n
                }
                val len = if (opus) Opus.encode(enc, pcm, samples, out, 0, out.size) else bigEndian(pcm, samples, out)
                if (len <= 0) continue
                if (!air.micSend(id, out, 0, len, step)) return
            }
        } finally {
            rec.release()
            if (enc != 0L) Opus.encoderFree(enc)
        }
    }

    companion object {
        /**
         * PCM 一包放多少个采样：手机要求了就照它的；没要求就取 20、10、5 毫秒里最长的、
         * 加密后整包不超过 1452 字节的那个（包头 12、校验 16、nonce 8，剩 1416 字节放声音）。
         */
        fun pcmSamples(rate: Int, frames: Int): Int {
            if (frames in 1..708) return frames
            var n = rate / 50
            while (n * 2 > 1416 && n > rate / 200) n /= 2
            return n
        }

        /** 采样写成高位在前的字节，返回字节数。 */
        fun bigEndian(pcm: ShortArray, samples: Int, out: ByteArray): Int {
            for (i in 0 until samples) {
                val v = pcm[i].toInt()
                out[i * 2] = (v shr 8).toByte()
                out[i * 2 + 1] = v.toByte()
            }
            return samples * 2
        }
    }
}
