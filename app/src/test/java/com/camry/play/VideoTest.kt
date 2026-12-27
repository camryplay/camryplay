package com.camry.play

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.view.Surface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 解码器建不起来时的重试。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class VideoTest {
    private val surface = Surface(SurfaceTexture(0))
    private val made = AtomicInteger()
    private val make = Video.make
    private val nap = Video.nap

    @After
    fun restore() {
        Video.surface(null)
        join()
        Video.make = make
        Video.nap = nap
    }

    private fun threads() = Thread.getAllStackTraces().keys.filter { it.name == "video" }

    private fun join() = threads().forEach {
        it.join(5000)
        assertTrue("解码线程没有结束", !it.isAlive)
    }

    private fun broken(s: Surface): MediaCodec {
        made.incrementAndGet()
        throw IllegalStateException("媒体服务没起来")
    }

    /** 一直建不成：试够次数就停，界面回来再重新数。 */
    @Test
    fun givesUpAfterSomeTries() {
        Video.make = ::broken
        Video.nap = {}
        Video.surface(surface)
        join()
        assertEquals(Video.TRIES, made.get())
        Video.surface(surface)
        join()
        assertEquals(Video.TRIES * 2, made.get())
    }

    /** 等着重试时界面走了又回来，给的是同一个 Surface：老的那条线程不能接着试，不然会有两个解码器抢。 */
    @Test
    fun oldTurnStopsWhenTheSameSurfaceComesBack() {
        val waiting = CountDownLatch(1)
        val go = CountDownLatch(1)
        Video.make = ::broken
        Video.nap = {
            waiting.countDown()
            go.await(5, TimeUnit.SECONDS)
        }
        Video.surface(surface)
        assertTrue(waiting.await(5, TimeUnit.SECONDS))
        val old = threads().single()
        Video.surface(null)
        Video.surface(surface)
        go.countDown()
        old.join(5000)
        join()
        assertEquals(1 + Video.TRIES, made.get())
    }
}
