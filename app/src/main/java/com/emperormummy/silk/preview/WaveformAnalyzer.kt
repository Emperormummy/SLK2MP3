package com.emperormummy.silk.preview

import java.io.BufferedInputStream
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.sqrt

/** 单个波形容器：min/max 为归一化到 [-1, 1] 的有符号极值，peak/rms 为归一化到 [0, 1] 的包络幅值。 */
data class WaveBucket(
    val min: Float,
    val max: Float,
    val peak: Float,
    val rms: Float,
)

/**
 * 波形峰值包络分析器（纯函数、无状态、O(N) 时间复杂度，可直接单测）。
 *
 * 全局峰值归一化：先找出所有桶中 `max(|min|, |max|)` 的最大值作为参考峰值，再把每桶的 min/max/peak/rms
 * 按比例归一化——因此最高桶的 `peak` 恰为 `1.0`（若整段静音则全为 `0.0`，不会产生 NaN）。
 */
object WaveformAnalyzer {
    const val MIN_VIEW_BUCKETS = 200
    const val MAX_VIEW_BUCKETS = 4000
    /** 缓存的基础包络桶数：宽度变化时只需 O(4000) 重采样，不必重读 PCM。 */
    const val BASE_BUCKETS = MAX_VIEW_BUCKETS

    /** 依据视图宽度（px）推导分桶数，约束在 200..4000。 */
    fun bucketCountForWidth(widthPx: Int): Int =
        (widthPx / 2).coerceIn(MIN_VIEW_BUCKETS, MAX_VIEW_BUCKETS)

    /**
     * 从内存采样数组计算包络。复杂度 O(N + B) 时间，O(B) 额外空间（B = bucketCount，N = samples.size）。
     * 桶边界使用 Long 乘法计算 `b * N / B`，避免长音频下 Int 乘法溢出。
     */
    fun compute(samples: ShortArray, bucketCount: Int): List<WaveBucket> {
        if (bucketCount <= 0) throw IllegalArgumentException("bucketCount 必须为正数")
        val n = samples.size
        if (n == 0) return List(bucketCount) { WaveBucket(0f, 0f, 0f, 0f) }
        val mins = IntArray(bucketCount) { Short.MAX_VALUE.toInt() }
        val maxs = IntArray(bucketCount) { Short.MIN_VALUE.toInt() }
        val sumSq = DoubleArray(bucketCount)
        val counts = LongArray(bucketCount)
        val longN = n.toLong()
        val bCount = bucketCount.toLong()
        for (b in 0 until bucketCount) {
            val start = (b.toLong() * longN / bCount).toInt()
            val end = ((b + 1).toLong() * longN / bCount).toInt().coerceAtLeast(start)
            for (i in start until end) {
                val v = samples[i].toInt()
                if (v < mins[b]) mins[b] = v
                if (v > maxs[b]) maxs[b] = v
                sumSq[b] += v.toDouble() * v
            }
            counts[b] = (end - start).toLong()
            if (counts[b] == 0L) { mins[b] = 0; maxs[b] = 0 }
        }
        return normalize(mins, maxs, sumSq, counts)
    }

    /**
     * 从磁盘上的 16-bit little-endian PCM 文件**分块流式**计算包络（不把整段 PCM 读进内存，供长音频使用）。
     * 复杂度 O(PCM 字节数 + B) 时间，O(B) 额外空间（B <= 4000）。
     *
     * @param channels 声道数；>1 时按帧均值下混为单声道后再统计（当前预览输出固定单声道）
     */
    fun fromPcmFile(
        pcmFile: File,
        sampleRate: Int,
        channels: Int = 1,
        bitsPerSample: Int = 16,
        bucketCount: Int = BASE_BUCKETS,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): List<WaveBucket> {
        require(bucketCount > 0) { "bucketCount 必须为正数" }
        require(bitsPerSample == 16) { "仅支持 16-bit PCM" }
        val bytesPerFrame = 2 * channels.coerceAtLeast(1)
        val totalFrames = (pcmFile.length() / bytesPerFrame).coerceAtLeast(0L)
        if (totalFrames == 0L) return emptyList()

        val mins = IntArray(bucketCount) { Short.MAX_VALUE.toInt() }
        val maxs = IntArray(bucketCount) { Short.MIN_VALUE.toInt() }
        val sumSq = DoubleArray(bucketCount)
        val counts = LongArray(bucketCount)

        val longB = bucketCount.toLong()
        // 顺序读取 chunkFrames 帧，按帧下标映射到目标桶下标（连续写入，读盘为纯顺序 IO）
        val chunkFrames = 32_768
        val byteBuf = ByteArray(chunkFrames * bytesPerFrame)
        var frameOffset = 0L
        onProgress?.invoke(0f)

        BufferedInputStream(pcmFile.inputStream(), 64 * 1024).use { input ->
            while (frameOffset < totalFrames) {
                if (isCancelled()) throw CancellationException("波形计算已取消")
                val wantFrames = minOf(chunkFrames.toLong(), totalFrames - frameOffset).toInt()
                val wantBytes = wantFrames * bytesPerFrame
                var off = 0
                while (off < wantBytes) {
                    val r = input.read(byteBuf, off, wantBytes - off)
                    if (r < 0) break
                    off += r
                }
                val gotFrames = off / bytesPerFrame
                if (gotFrames == 0) break

                // 逐帧映射到桶（同一 chunk 内桶下标单调不减）
                var curBucket = (((frameOffset * longB) / totalFrames).toInt()).coerceIn(0, bucketCount - 1)
                var curBucketEndFrame = (curBucket + 1L) * totalFrames / longB
                for (f in 0 until gotFrames) {
                    val absFrame = frameOffset + f
                    while (absFrame >= curBucketEndFrame && curBucket < bucketCount - 1) {
                        curBucket++
                        curBucketEndFrame = (curBucket + 1L) * totalFrames / longB
                    }
                    val base = f * bytesPerFrame
                    var sampleSum = 0
                    for (ch in 0 until channels) {
                        val p = base + ch * 2
                        val lo = byteBuf[p].toInt() and 0xFF
                        val hi = byteBuf[p + 1].toInt() // 保留符号扩展
                        sampleSum += (hi shl 8) or lo
                    }
                    val v = sampleSum / channels
                    if (v < mins[curBucket]) mins[curBucket] = v
                    if (v > maxs[curBucket]) maxs[curBucket] = v
                    sumSq[curBucket] += v.toDouble() * v
                    counts[curBucket]++
                }
                frameOffset += gotFrames
                onProgress?.invoke((frameOffset.toFloat() / totalFrames).coerceIn(0f, 1f))
            }
        }
        return normalize(mins, maxs, sumSq, counts)
    }

    /**
     * 把基础包络重采样到目标桶数（视图宽度变化 / 横屏切换时使用）。
     * 复杂度 O(B + targetCount)，不触碰磁盘。
     */
    fun resample(buckets: List<WaveBucket>, targetCount: Int): List<WaveBucket> {
        if (targetCount <= 0) throw IllegalArgumentException("targetCount 必须为正数")
        if (buckets.isEmpty()) return List(targetCount) { WaveBucket(0f, 0f, 0f, 0f) }
        if (buckets.size == targetCount) return buckets
        val bSize = buckets.size.toLong()
        val out = ArrayList<WaveBucket>(targetCount)
        for (i in 0 until targetCount) {
            val start = (i.toLong() * bSize / targetCount).toInt()
            val end = ((i + 1L).toLong() * bSize / targetCount).toInt().coerceAtLeast(start + 1).coerceAtMost(buckets.size)
            var mn = Float.MAX_VALUE
            var mx = -Float.MAX_VALUE
            var pk = 0f
            var rmsSum = 0f
            var n = 0
            for (j in start until end) {
                val b = buckets[j]
                if (b.min < mn) mn = b.min
                if (b.max > mx) mx = b.max
                if (b.peak > pk) pk = b.peak
                rmsSum += b.rms
                n++
            }
            out += if (n == 0) buckets[start] else WaveBucket(mn, mx, pk, rmsSum / n)
        }
        return out
    }

    private fun normalize(
        mins: IntArray,
        maxs: IntArray,
        sumSq: DoubleArray,
        counts: LongArray,
    ): List<WaveBucket> {
        val b = mins.size
        var globalPeak = 0.0
        for (i in 0 until b) {
            val m = maxOf(kotlin.math.abs(mins[i]), kotlin.math.abs(maxs[i])).toDouble()
            if (m > globalPeak) globalPeak = m
        }
        val denom = if (globalPeak <= 0.0) 1.0 else globalPeak
        return List(b) { i ->
            val c = counts[i].coerceAtLeast(1L)
            val rmsNorm = (sqrt(sumSq[i] / c) / denom).coerceIn(0.0, 1.0)
            val minN = (mins[i] / denom).toFloat().coerceIn(-1f, 1f)
            val maxN = (maxs[i] / denom).toFloat().coerceIn(-1f, 1f)
            val peakN = maxOf(kotlin.math.abs(minN), kotlin.math.abs(maxN)).coerceIn(0f, 1f)
            WaveBucket(min = minN, max = maxN, peak = peakN, rms = rmsNorm.toFloat().coerceIn(0f, 1f))
        }
    }
}
