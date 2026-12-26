package com.emperormummy.silk.preview

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 播放状态（`Loading` / `Error` 由上层 ViewModel 在进入播放前管理）。 */
enum class PlayerPlaybackStatus { Waveform, Playing, Paused }

data class PlayerSnapshot(
    val status: PlayerPlaybackStatus = PlayerPlaybackStatus.Waveform,
    val positionFrame: Long = 0L,
    val totalFrames: Long = 0L,
)

/**
 * 对 `android.media.AudioTrack` 的最小抽象（单声道/多声道 PCM16 写入）。
 * 单元测试可注入 Fake 实现，不需要真机或 Robolectric。
 *
 * 约定：`write` 必须是非阻塞或近似立即返回的（生产实现使用 `WRITE_NON_BLOCKING`）：
 * - 返回 `> 0`：本次实际写入的 PCM 帧数；
 * - 返回 `0`：缓冲区暂时已满，稍后重试（**不是错误，不能中断写循环**）；
 * - 返回 `< 0`：底层写失败。
 */
interface AudioTrackHandle {
    fun play()
    fun pause()
    fun release()
    fun write(buffer: ShortArray, offset: Int, size: Int): Int

    /** 自本次播放会话开始已被消费播放的 PCM 帧数。 */
    val playbackHeadPosition: Long
}

fun interface AudioTrackFactory {
    /** 返回配置好的未播放 AudioTrack 封装；创建失败返回 null。 */
    fun create(sampleRate: Int, channels: Int): AudioTrackHandle?
}

/** PCM 随机帧读取接口（seek 直接按目标帧读取缓存 PCM，无需重新解码压缩包）。 */
interface PcmSource {
    val totalFrames: Long
    fun readAt(frameOffset: Long, dest: ShortArray): Int
    fun close()
}

/** 基于 `RandomAccessFile` 的 16-bit LE PCM 随机帧读取器（纯 JVM，读写同步锁保护）。 */
class FilePcmSource(private val pcmFile: File, override val totalFrames: Long) : PcmSource {
    private val lock = Any()
    private var raf: RandomAccessFile? = RandomAccessFile(pcmFile, "r")

    override fun readAt(frameOffset: Long, dest: ShortArray): Int = synchronized(lock) {
        val file = raf ?: return 0
        if (frameOffset < 0L || frameOffset >= totalFrames || dest.isEmpty()) return 0
        val wantFrames = minOf(dest.size.toLong(), totalFrames - frameOffset).toInt()
        val bytes = ByteArray(wantFrames * 2)
        file.seek(frameOffset * 2L)
        var off = 0
        while (off < bytes.size) {
            val r = file.read(bytes, off, bytes.size - off)
            if (r <= 0) break
            off += r
        }
        val frames = off / 2
        for (i in 0 until frames) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt() // 保留符号扩展（负采样值正确还原）
            dest[i] = ((hi shl 8) or lo).toShort()
        }
        frames
    }

    override fun close() = synchronized(lock) {
        runCatching { raf?.close() }
        raf = null
    }
}

/**
 * 录音机风格的 PCM 流式播放器（非阻塞 AudioTrack + 串行会话控制）。
 *
 * 为什么这样设计（针对拖动进度后卡死/不跟手/无声音的根因）：
 * 1. **所有控制操作串行、离开主线程**：`play/pause/seekToFrame/release` 都投递到独立的单并发
 *    [controlDispatcher] 顺序执行，主线程永不直接调用 `AudioTrack.create/play/pause/release`，
 *    连续快速 seek 也只会按顺序干净落地，不会并发踩踏。
 * 2. **非阻塞 write**：写线程调用 `write` 只在 `writeLock` 内执行一次非阻塞 `write`（微秒级），
 *    缓冲区满返回 `0` 时 `delay(12ms)` 重试，绝不把锁攥在手里等硬件消费；因此 `pause/seek/release`
 *    获取 `writeLock` 永远是即时完成，不存在主线程 ANR 或死锁。
 * 3. **代次隔离 + 局部帧游标**：每个写协程只维护自己的局部 `nextFrameToWrite`；写完后只有在
 *    `gen == generation && track === myTrack` 时才会更新共享 `submittedFrame`——旧会话写线程
 *    即便在 seek 之后才返回，也绝不可能污染新会话的 `submittedFrame`（旧版正是因此跳 EOF 卡死）。
 * 4. **异常不僵死**：底层写返回 `<0` 或读盘提前耗尽时，立即把会话收敛到 `Paused` 并释放轨道，
 *    绝不留下「界面显示播放中、实际没声音且进度不动」的假播放状态。
 * 5. **独立控制作用域**：[controllerScope] 不依赖外部传入的 ViewModel scope 存活，
 *    即使 ViewModel 正在销毁也能保证执行完最后一次轨道释放。
 */
class PcmPlayerController(
    scope: CoroutineScope, // 保留构造签名兼容（内部使用独立 controllerScope 确保 release 必达）
    private val trackFactory: AudioTrackFactory,
    private val pcmSource: PcmSource,
    private val sampleRate: Int,
    private val channels: Int = 1,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tickerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val controlDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    initialPositionFrame: Long = 0L,
) {
    private val stateLock = Any()
    private val writeLock = Any()
    private val totalFrames: Long = pcmSource.totalFrames

    private val _snapshot = MutableStateFlow(
        PlayerSnapshot(
            status = PlayerPlaybackStatus.Waveform,
            positionFrame = initialPositionFrame.coerceIn(0L, totalFrames),
            totalFrames = totalFrames,
        ),
    )
    val snapshot: StateFlow<PlayerSnapshot> = _snapshot.asStateFlow()

    private val controllerScope = CoroutineScope(SupervisorJob() + controlDispatcher)

    private var closed = false
    private var generation = 0L
    private var track: AudioTrackHandle? = null
    private var writerJob: Job? = null
    private var tickerJob: Job? = null
    /** 当前 AudioTrack 会话对应的第一个 PCM 帧下标（playbackHeadPosition=0 处）。 */
    private var startFrame: Long = 0L
    /** 下一个要写入 AudioTrack 的 PCM 帧下标（仅当前有效会话可写）。 */
    private var submittedFrame: Long = 0L

    /** 开始播放：处于暂停且轨道存在时原位续播；否则（含已播完）新建轨道从头/当前位置播放。 */
    fun play() {
        controllerScope.launch {
            if (closed) return@launch
            val snap = _snapshot.value
            val existing = track
            if (snap.status == PlayerPlaybackStatus.Paused && existing != null) {
                val gen = ++generation
                val started = runCatching { existing.play(); true }.getOrDefault(false)
                if (!started) {
                    // 续播失败：释放旧轨道，下次点击走全新会话
                    releaseTrackLocked()
                    _snapshot.value = snap.copy(status = PlayerPlaybackStatus.Paused)
                    return@launch
                }
                val pos = (startFrame + safeHeadPosition(existing)).coerceIn(startFrame, totalFrames)
                submittedFrame = maxOf(submittedFrame, pos)
                _snapshot.value = snap.copy(status = PlayerPlaybackStatus.Playing, positionFrame = pos)
                launchWriterLocked(gen, existing, submittedFrame)
                launchTickerLocked(gen, existing)
            } else {
                val target = if (snap.positionFrame >= totalFrames || snap.positionFrame < 0L) 0L else snap.positionFrame
                startNewSessionLocked(gen = ++generation, startAtFrame = target, autoPlay = true)
            }
        }
    }

    fun pause() {
        controllerScope.launch { pauseInternal() }
    }

    /** 按比例 seek（fraction in 0..1）。播放中保持继续播放，暂停中保持暂停。 */
    fun seekToFraction(fraction: Float) {
        seekToFrame((fraction.coerceIn(0f, 1f) * totalFrames).toLong())
    }

    /** 精确跳转到目标 PCM 帧。若目标在文件尾，则停在末尾（下次 play 从头开始）。 */
    fun seekToFrame(frame: Long) {
        controllerScope.launch {
            if (closed) return@launch
            val target = frame.coerceIn(0L, totalFrames)
            val wasPlaying = _snapshot.value.status == PlayerPlaybackStatus.Playing
            startNewSessionLocked(
                gen = ++generation,
                startAtFrame = target,
                autoPlay = wasPlaying && target < totalFrames,
            )
            _snapshot.value = if (target >= totalFrames) {
                _snapshot.value.copy(status = PlayerPlaybackStatus.Waveform, positionFrame = totalFrames)
            } else {
                _snapshot.value.copy(positionFrame = target)
            }
        }
    }

    /** 释放 AudioTrack、停止协程并关闭 PCM 源。可重复调用；任务内执行完后销毁内部作用域。 */
    fun release() {
        controllerScope.launch {
            if (!closed) {
                closed = true
                generation++
                cancelJobsLocked()
                releaseTrackLocked()
                runCatching { pcmSource.close() }
                _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Waveform)
            }
            controllerScope.cancel()
        }
    }

    // ---------------------------------------------------------------- 内部（均在 controlDispatcher 串行执行）

    private fun pauseInternal() {
        if (closed || _snapshot.value.status != PlayerPlaybackStatus.Playing) return
        generation++
        cancelJobsLocked()
        val t = track
        val pos = if (t != null) {
            val p = synchronized(writeLock) {
                val head = safeHeadPosition(t)
                runCatching { t.pause() }
                (startFrame + head).coerceIn(startFrame, totalFrames)
            }
            // 恢复写入位置不得早于已播放位置，否则续播会重复播放重叠片段
            submittedFrame = maxOf(submittedFrame, p)
            p
        } else {
            _snapshot.value.positionFrame.coerceIn(0L, totalFrames)
        }
        _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Paused, positionFrame = pos)
    }

    private fun startNewSessionLocked(gen: Long, startAtFrame: Long, autoPlay: Boolean) {
        cancelJobsLocked()
        releaseTrackLocked()
        startFrame = startAtFrame
        submittedFrame = startAtFrame

        if (startAtFrame >= totalFrames) {
            _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Waveform, positionFrame = totalFrames)
            return
        }
        val newTrack = runCatching { trackFactory.create(sampleRate, channels) }.getOrNull()
        if (newTrack == null) {
            _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Paused, positionFrame = startAtFrame)
            return
        }
        track = newTrack
        if (autoPlay) {
            val started = runCatching { newTrack.play(); true }.getOrDefault(false)
            if (!started) {
                releaseTrackLocked()
                _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Paused, positionFrame = startAtFrame)
                return
            }
            _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Playing, positionFrame = startAtFrame)
            launchWriterLocked(gen, newTrack, startAtFrame)
            launchTickerLocked(gen, newTrack)
        } else {
            _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Paused, positionFrame = startAtFrame)
        }
    }

    private fun launchWriterLocked(gen: Long, myTrack: AudioTrackHandle, fromFrame: Long) {
        submittedFrame = fromFrame
        writerJob = controllerScope.launch(ioDispatcher) {
            val chunk = ShortArray(WRITER_CHUNK_FRAMES)
            // 纯局部游标：只属于本次会话，任何旧协程都无法用它覆盖新会话进度
            var nextFrameToWrite = fromFrame
            try {
                while (currentCoroutineContext().isActive && nextFrameToWrite < totalFrames) {
                    if (isStale(gen)) return@launch
                    val read = runCatching { pcmSource.readAt(nextFrameToWrite, chunk) }.getOrDefault(0)
                    if (read <= 0) break

                    var written = 0
                    while (written < read) {
                        if (!currentCoroutineContext().isActive || isStale(gen)) return@launch
                        val n = synchronized(writeLock) {
                            if (closed || track !== myTrack || gen != generation) {
                                -2 // 轨道已被新会话替换：直接退出，绝不碰共享状态
                            } else {
                                runCatching { myTrack.write(chunk, written, read - written) }.getOrDefault(-1)
                            }
                        }
                        when {
                            n == -2 -> return@launch
                            n < 0 -> {
                                failSessionAndRelease(gen, myTrack, positionFallback = nextFrameToWrite)
                                return@launch
                            }
                            n == 0 -> {
                                // 非阻塞缓冲满：短暂让出协程后重试，不退出循环、不计入已写帧数
                                delay(NON_BLOCKING_RETRY_MS)
                            }
                            else -> {
                                written += n
                                nextFrameToWrite += n
                                synchronized(stateLock) {
                                    if (!closed && track === myTrack && gen == generation) {
                                        submittedFrame = nextFrameToWrite
                                    }
                                }
                            }
                        }
                    }
                }
                if (!isStale(gen) && nextFrameToWrite < totalFrames) {
                    // 非正常读到末尾但游标远未到最后（文件被外部清缓存等）：收敛到暂停，不挂假 Playing
                    failSessionAndRelease(gen, myTrack, positionFallback = nextFrameToWrite)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!isStale(gen)) {
                    failSessionAndRelease(gen, myTrack, positionFallback = nextFrameToWrite)
                }
            }
        }
    }

    private fun launchTickerLocked(gen: Long, myTrack: AudioTrackHandle) {
        tickerJob = controllerScope.launch(tickerDispatcher) {
            while (currentCoroutineContext().isActive && !isStale(gen)) {
                var finished = false
                synchronized(stateLock) {
                    if (closed || track !== myTrack || _snapshot.value.status != PlayerPlaybackStatus.Playing) {
                        finished = true
                    } else {
                        val head = safeHeadPosition(myTrack)
                        val pos = (startFrame + head).coerceIn(startFrame, totalFrames)
                        val tolerance = (sampleRate * 15L / 1000L).coerceAtLeast(64L)
                        val endHead = (totalFrames - startFrame - tolerance).coerceAtLeast(0L)
                        if (submittedFrame >= totalFrames && head >= endHead) {
                            synchronized(writeLock) {
                                runCatching { myTrack.pause() }
                                runCatching { myTrack.release() }
                            }
                            track = null
                            _snapshot.value = PlayerSnapshot(
                                status = PlayerPlaybackStatus.Waveform,
                                positionFrame = totalFrames,
                                totalFrames = totalFrames,
                            )
                            finished = true
                        } else {
                            _snapshot.value = _snapshot.value.copy(positionFrame = pos)
                        }
                    }
                }
                if (finished) break
                delay(POSITION_POLL_INTERVAL_MS)
            }
        }
    }

    private fun failSessionAndRelease(gen: Long, myTrack: AudioTrackHandle, positionFallback: Long) {
        synchronized(stateLock) {
            if (closed || gen != generation || track !== myTrack) return
            val pos = (startFrame + safeHeadPosition(myTrack))
                .coerceIn(startFrame, totalFrames)
                .let { p -> if (p > startFrame) p else positionFallback.coerceIn(0L, totalFrames) }
            synchronized(writeLock) { runCatching { myTrack.pause() } }
            // 取消写/读协程（写协程自取消不影响后续非挂起清理代码执行）
            cancelJobsLocked()
            releaseTrackLocked()
            _snapshot.value = _snapshot.value.copy(status = PlayerPlaybackStatus.Paused, positionFrame = pos)
        }
    }

    private fun safeHeadPosition(handle: AudioTrackHandle): Long =
        runCatching { handle.playbackHeadPosition }.getOrDefault(0L).coerceAtLeast(0L)

    private fun isStale(gen: Long): Boolean = synchronized(stateLock) { closed || gen != generation }

    private fun cancelJobsLocked() {
        writerJob?.cancel()
        tickerJob?.cancel()
        writerJob = null
        tickerJob = null
    }

    private fun releaseTrackLocked() {
        val old = track
        track = null
        if (old != null) {
            synchronized(writeLock) {
                runCatching { old.pause() }
                runCatching { old.release() }
            }
        }
    }

    companion object {
        private const val WRITER_CHUNK_FRAMES = 2048 // 24kHz 下约 85ms 一片
        private const val NON_BLOCKING_RETRY_MS = 12L // 非阻塞缓冲满重试间隔（约一帧屏幕刷新内）
        private const val POSITION_POLL_INTERVAL_MS = 50L // 每秒 20 次播放头刷新
    }
}
