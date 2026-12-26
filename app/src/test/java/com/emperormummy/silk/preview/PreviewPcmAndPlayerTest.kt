package com.emperormummy.silk.preview

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 验证「波形/播放复用一次解码的缓存 PCM」以及播放器在 fake AudioTrack 下的 seek/release/并发安全。
 * 解码器用假实现（不加载 native lib，纯 JVM 可运行）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PreviewPcmAndPlayerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun synthSilk(packets: Int = 6): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("#!SILK_V3".toByteArray(Charsets.US_ASCII))
        repeat(packets) {
            out.write(40); out.write(0)
            out.write(ByteArray(40) { (it + 1).toByte() })
        }
        return out.toByteArray()
    }

    @Test
    fun `waveform and playback share one PCM decode via preview cache`() = runTest {
        val calls = AtomicInteger(0)
        val fakeDecoder = object : VoicePcmDecoder {
            override fun decodeToPcm(inputSilkFile: File, outputPcmFile: File) {
                calls.incrementAndGet()
                outputPcmFile.writeBytes(ByteArray(48_000) { (it % 127).toByte() })
            }
        }
        val cache = PreviewCache(tmp.newFolder("pcmcache"))
        val repo = PreviewPcmRepository(cache, fakeDecoder)
        val input = tmp.newFile("voice.slk").apply { writeBytes(synthSilk()) }
        val key = PreviewCacheKey.compute("content://test/1", input.length(), 100L, PreviewDecoderSpec.DECODER_VERSION, 24_000, 1)

        val first = repo.obtainPcm(key, input, input.length(), 100L) { _, _ -> }
        assertTrue(first.isSuccess)
        val firstVal = first.valueOrNull()!!
        assertFalse(firstVal.fromCache)
        assertEquals(1, calls.get())
        assertEquals(24_000, firstVal.sidecar.sampleRate)
        assertEquals(24_000L, firstVal.sidecar.sampleFrames)
        assertEquals(1_000L, VoiceMetrics.pcmDurationMs(firstVal.sidecar.sampleFrames, firstVal.sidecar.sampleRate))

        val second = repo.obtainPcm(key, input, input.length(), 100L) { _, _ -> }
        assertTrue(second.isSuccess)
        assertTrue(second.valueOrNull()!!.fromCache)
        assertEquals(1, calls.get())
    }

    @Test
    fun `corrupt or empty decode output returns structured DecodeEmpty`() = runTest {
        val emptyDecoder = object : VoicePcmDecoder {
            override fun decodeToPcm(inputSilkFile: File, outputPcmFile: File) {
                outputPcmFile.writeBytes(ByteArray(0))
            }
        }
        val root = tmp.newFolder("emptycache")
        val cache = PreviewCache(root)
        val repo = PreviewPcmRepository(cache, emptyDecoder)
        val input = tmp.newFile("bad.slk").apply { writeBytes(synthSilk()) }
        val res = repo.obtainPcm("c".repeat(64), input, input.length(), 0L) { _, _ -> }
        assertFalse(res.isSuccess)
        assertEquals(VoicePreviewError.DecodeEmpty, res.errorOrNull())
        val pcmFiles = File(root, "preview_pcm").listFiles()
        assertTrue(pcmFiles == null || pcmFiles.isEmpty())
    }

    @Test
    fun `FilePcmSource reads exact frame offsets and PcmPlayerController releases fake AudioTrack on seek`() {
        val pcm = File(tmp.root, "seek.pcm")
        val data = ByteArray(2_000)
        for (i in 0 until 1_000) {
            data[i * 2] = (i and 0xFF).toByte()
            data[i * 2 + 1] = ((i shr 8) and 0xFF).toByte()
        }
        pcm.writeBytes(data)
        val source = FilePcmSource(pcm, 1_000L)
        val buf = ShortArray(16)
        assertEquals(16, source.readAt(123L, buf))
        assertEquals(123.toShort(), buf[0])
        assertEquals(138.toShort(), buf[15])
        val tailBuf = ShortArray(20)
        assertEquals(5, source.readAt(995L, tailBuf))
        assertEquals(999.toShort(), tailBuf[4])
        source.close()

        val releasedCount = AtomicInteger(0)
        var factoryCalls = 0
        val factory = AudioTrackFactory { _, _ ->
            factoryCalls++
            object : AudioTrackHandle {
                override fun play() {}
                override fun pause() {}
                override fun release() { releasedCount.incrementAndGet() }
                override fun write(buffer: ShortArray, offset: Int, size: Int): Int = size
                override val playbackHeadPosition: Long = 0L
            }
        }
        val pcmFile2 = tmp.newFile("play.pcm").apply { writeBytes(ByteArray(20_000)) }
        val ctrlScope = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined)
        val ctrl = PcmPlayerController(
            scope = ctrlScope,
            trackFactory = factory,
            pcmSource = FilePcmSource(pcmFile2, 10_000L),
            sampleRate = 24_000,
            ioDispatcher = Dispatchers.Unconfined,
            tickerDispatcher = UnconfinedTestDispatcher(),
            controlDispatcher = Dispatchers.Unconfined,
        )
        ctrl.play()
        assertEquals(1, factoryCalls)
        ctrl.seekToFrame(2_500L)
        assertEquals(2, factoryCalls) // seek 新建了干净轨道
        assertEquals(1, releasedCount.get()) // 旧轨道被立即释放，无泄漏
        assertEquals(2_500L, ctrl.snapshot.value.positionFrame)
        ctrl.release()
        // release 在 Unconfined 上立即同步执行清理
        assertEquals(2, releasedCount.get())
        ctrl.release()
        assertEquals(2, releasedCount.get())
        assertNotNull(ctrl.snapshot.value)
    }

    @Test
    fun `late finishing write from old session never corrupts new session frame cursor`() = runBlocking {
        // 复现：写线程正在 write 旧轨道时用户拖动进度条 seek，旧 write 随后返回成功 n 帧，
        // 旧代码无条件 submittedFrame += n 会污染新会话起点，导致新会话跳帧甚至直接触发 EOF 卡死。
        val totalFrames = 480_000L // 20 秒
        val readOffsets = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val fakePcm = object : PcmSource {
            override val totalFrames: Long = totalFrames
            override fun readAt(frameOffset: Long, dest: ShortArray): Int {
                readOffsets += frameOffset
                return minOf(dest.size.toLong(), totalFrames - frameOffset).toInt()
            }
            override fun close() {}
        }

        val firstWriteEntered = CountDownLatch(1)
        val releaseFirstWrite = CountDownLatch(1)
        val trackIndex = AtomicInteger(0)
        val track2Writes = AtomicInteger(0)

        val factory = AudioTrackFactory { _, _ ->
            val idx = trackIndex.incrementAndGet()
            if (idx == 1) {
                object : AudioTrackHandle {
                    override fun play() {}
                    override fun pause() {}
                    override fun release() {}
                    override fun write(buffer: ShortArray, offset: Int, size: Int): Int {
                        firstWriteEntered.countDown()
                        releaseFirstWrite.await(2, TimeUnit.SECONDS)
                        return size // 晚到的旧会话成功写入 n 帧
                    }
                    override val playbackHeadPosition: Long = 0L
                }
            } else {
                object : AudioTrackHandle {
                    @Volatile private var head: Long = 0L
                    override fun play() {}
                    override fun pause() {}
                    override fun release() {}
                    override fun write(buffer: ShortArray, offset: Int, size: Int): Int {
                        // 第二会话只写一点点后改为返回 0（缓冲满），便于精确观察游标推进
                        val round = track2Writes.incrementAndGet()
                        return if (round <= 1) size else 0
                    }
                    override val playbackHeadPosition: Long get() = head
                }
            }
        }

        val ctrl = PcmPlayerController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            trackFactory = factory,
            pcmSource = fakePcm,
            sampleRate = 24_000,
            ioDispatcher = Dispatchers.IO,
            tickerDispatcher = Dispatchers.IO,
            controlDispatcher = Dispatchers.IO.limitedParallelism(1),
        )
        try {
            ctrl.play()
            assertTrue("第一次写入应已开始", firstWriteEntered.await(1, TimeUnit.SECONDS))

            // 在第一会话 write 尚未返回时发起 seek 到 240_000 帧（第 10 秒）
            ctrl.seekToFrame(240_000L)
            // 让旧 write 晚一步成功返回 size
            releaseFirstWrite.countDown()
            Thread.sleep(300)

            val session2Reads = readOffsets.filter { it >= 200_000L }
            assertTrue("新会话必须从目标帧 240000 开始读取，实际 read 序列尾部=${readOffsets.takeLast(8)}", session2Reads.isNotEmpty())
            assertEquals(240_000L, session2Reads.first())
            assertTrue("新会话读盘游标不应跳帧（旧会话返回值不得累加进来）", session2Reads.all { it >= 240_000L })
            assertTrue(session2Reads.zipWithNext().all { (a, b) -> b >= a })
            assertEquals(PlayerPlaybackStatus.Playing, ctrl.snapshot.value.status)
        } finally {
            ctrl.release()
            Thread.sleep(100)
        }
    }

    @Test
    fun `non-blocking write returning zero retries instead of exiting into stuck Playing`() = runTest {
        val standardTestDispatcher = StandardTestDispatcher(testScheduler)
        val totalFrames = 48_000L // 2 秒
        val fakePcm = object : PcmSource {
            override val totalFrames: Long = totalFrames
            override fun readAt(frameOffset: Long, dest: ShortArray): Int =
                minOf(dest.size.toLong(), totalFrames - frameOffset).toInt()
            override fun close() {}
        }
        var zeroCallsLeft = 6
        var headFrames = 0L
        var totalWritten = 0L
        val handle = object : AudioTrackHandle {
            override fun play() {}
            override fun pause() {}
            override fun release() {}
            override fun write(buffer: ShortArray, offset: Int, size: Int): Int {
                if (zeroCallsLeft > 0) {
                    zeroCallsLeft--
                    return 0 // 模拟非阻塞缓冲满返回 0
                }
                totalWritten += size
                return size
            }
            override val playbackHeadPosition: Long get() = headFrames
        }
        val ctrl = PcmPlayerController(
            scope = backgroundScope,
            trackFactory = AudioTrackFactory { _, _ -> handle },
            pcmSource = fakePcm,
            sampleRate = 24_000,
            ioDispatcher = standardTestDispatcher,
            tickerDispatcher = standardTestDispatcher,
            controlDispatcher = standardTestDispatcher,
        )
        try {
            ctrl.play()
            advanceTimeBy(30) // 前几次 write 返回 0 的重试期
            runCurrent()
            assertEquals(PlayerPlaybackStatus.Playing, ctrl.snapshot.value.status)
            assertEquals("缓冲满返回 0 时不能推进已提交帧数", 0L, totalWritten)

            advanceTimeBy(200)
            runCurrent()
            assertTrue("恢复非 0 后应继续写入 PCM", totalWritten > 0L)
            assertEquals(PlayerPlaybackStatus.Playing, ctrl.snapshot.value.status)
        } finally {
            ctrl.release()
            advanceTimeBy(10); runCurrent()
        }
    }

    @Test
    fun `pause then seek then play works cleanly and release works after external scope cancelled`() = runTest {
        val standardTestDispatcher = StandardTestDispatcher(testScheduler)
        var headFrames = 0L
        val fakePcm = object : PcmSource {
            override val totalFrames: Long = 240_000L
            override fun readAt(frameOffset: Long, dest: ShortArray): Int =
                minOf(dest.size.toLong(), totalFrames - frameOffset).toInt()
            override fun close() {}
        }
        val released = AtomicInteger(0)
        val handle = object : AudioTrackHandle {
            override fun play() {}
            override fun pause() {}
            override fun release() { released.incrementAndGet() }
            override fun write(buffer: ShortArray, offset: Int, size: Int): Int = 0 // 保持缓冲满不提前写完
            override val playbackHeadPosition: Long get() = headFrames
        }
        val externalScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val ctrl = PcmPlayerController(
            scope = externalScope,
            trackFactory = AudioTrackFactory { _, _ -> handle },
            pcmSource = fakePcm,
            sampleRate = 24_000,
            ioDispatcher = standardTestDispatcher,
            tickerDispatcher = standardTestDispatcher,
            controlDispatcher = standardTestDispatcher,
        )
        try {
            ctrl.play()
            advanceTimeBy(100); runCurrent()
            headFrames = 10_000L
            advanceTimeBy(60); runCurrent()
            ctrl.pause()
            advanceTimeBy(10); runCurrent()
            assertEquals(PlayerPlaybackStatus.Paused, ctrl.snapshot.value.status)

            // seek 会销毁旧暂停轨道（release #1）并新建干净轨道
            ctrl.seekToFrame(50_000L)
            advanceTimeBy(10); runCurrent()
            assertEquals(50_000L, ctrl.snapshot.value.positionFrame)
            assertEquals(PlayerPlaybackStatus.Paused, ctrl.snapshot.value.status)

            headFrames = 0L
            ctrl.play() // 从 Paused 且轨道存在 -> 原位续播当前轨道，不新建
            advanceTimeBy(10); runCurrent()
            assertEquals(PlayerPlaybackStatus.Playing, ctrl.snapshot.value.status)
            headFrames = 2_400L
            advanceTimeBy(60); runCurrent()
            assertEquals(52_400L, ctrl.snapshot.value.positionFrame)

            // 模拟 ViewModel 外部作用域已被取消后调用 release，仍必须真正释放 AudioTrack（release #2）
            externalScope.cancel()
            ctrl.release()
            advanceTimeBy(10); runCurrent()
            assertEquals(2, released.get())
        } finally {
            ctrl.release()
            advanceTimeBy(10); runCurrent()
        }
    }
}
