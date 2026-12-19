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
import java.nio.ByteBuffer

/**
 * 手机送来的声音的播放，和麦克风的上行。
 * 每一路音频一个系统的 AudioTrack：PCM 直接写；Opus 用车机系统的 libopus 解；AAC 用系统的解码器解。
 * [open] 在控制连接的线程上调，[data]、[close] 在那一路自己的线程上调，所以一路之内不用加锁；每包不分配内存。
 * 混音、输出到哪个喇叭都是系统的事。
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
            track = AudioTrack(
                AudioAttributes.Builder().setUsage(usage).setContentType(if (main) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                min * 2, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
            )
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw IllegalStateException("系统的播放通道建不起来")
            }
            try {
                when (codec) {
                    Info.OPUS -> {
                        opus = Opus.decoderNew(48000)
                        if (opus == 0L) throw IllegalStateException("Opus 解码器建不起来")
                        pcm = ShortArray(5760)          // 一个包最长 120 毫秒
                    }
                    Info.AAC -> {
                        val f = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, channels)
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

        fun write(buf: ByteArray, off: Int, len: Int) {
            mic?.heard()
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
                    track.write(buf, off, end - off)
                }
                Info.OPUS -> {
                    val p = pcm!!
                    val n = Opus.decode(opus, buf, off, len, p)
                    if (n > 0) track.write(p, 0, n)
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
                    if (out != null && info.size > 0) track.write(out, info.size, AudioTrack.WRITE_BLOCKING)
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
