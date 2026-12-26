package com.emperormummy.silk.preview

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 波形分桶包络算法单测（纯 JVM）。 */
class WaveformAnalyzerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `global peak normalization makes loudest bucket peak 1 and preserves min max signs`() {
        // 前一半满幅正负交替，后一半只有 1/4 幅度的正半波
        val n = 24_000
        val samples = ShortArray(n) { i ->
            if (i < n / 2) (if (i % 2 == 0) 32_000 else -32_000).toShort() else 8_000.toShort()
        }
        val buckets = WaveformAnalyzer.compute(samples, 200)
        assertEquals(200, buckets.size)
        // 前 100 桶包含 ±32000，归一化后 peak 必须为 1.0、min 为负、max 为正
        assertEquals(1.0f, buckets[0].peak, 1e-5f)
        assertTrue(buckets[0].min < 0f)
        assertTrue(buckets[0].max > 0f)
        assertTrue(buckets[0].max <= 1.0f && buckets[0].min >= -1.0f)
        // 后半段幅度是 8000/32000 = 0.25
        assertEquals(0.25f, buckets.last().peak, 1e-4f)
        assertEquals(0.25f, buckets.last().min, 1e-4f)
        assertTrue(buckets.all { it.peak in 0f..1f && !it.peak.isNaN() })
    }

    @Test
    fun `silence produces all zero buckets without NaN`() {
        val buckets = WaveformAnalyzer.compute(ShortArray(4800), 300)
        assertEquals(300, buckets.size)
        assertTrue(buckets.all { it.min == 0f && it.max == 0f && it.peak == 0f && it.rms == 0f })
    }

    @Test
    fun `bucketCount range and width mapping stay within 200 to 4000`() {
        assertEquals(200, WaveformAnalyzer.bucketCountForWidth(50))
        assertEquals(200, WaveformAnalyzer.bucketCountForWidth(400))
        assertEquals(4000, WaveformAnalyzer.bucketCountForWidth(100_000))
        val b200 = WaveformAnalyzer.compute(ShortArray(2000) { 1000 }, 200)
        assertEquals(200, b200.size)
        try {
            WaveformAnalyzer.compute(ShortArray(10), 0)
            throw AssertionError("bucketCount=0 应抛 IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // 预期行为
        }
    }

    @Test
    fun `resample merges min and max envelopes conservatively`() {
        val base = List(4000) { i -> WaveBucket(min = -1f, max = if (i == 3999) 1f else 0.2f, peak = if (i == 3999) 1f else 0.2f, rms = 0.1f) }
        val small = WaveformAnalyzer.resample(base, 200)
        assertEquals(200, small.size)
        assertEquals(1.0f, small.last().max, 1e-5f)
        assertEquals(1.0f, small.maxOf { it.peak }, 1e-5f)
        assertTrue(small.all { it.min <= 0f })
    }

    @Test
    fun `streaming fromPcmFile matches in-memory compute on same PCM data`() {
        val n = 50_000
        val samples = ShortArray(n) { i -> ((i % 97) * 300 - 14_000).toShort() }
        val pcmFile = tmp.newFile("sample.pcm")
        val bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = samples[i].toInt()
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        pcmFile.writeBytes(bytes)

        val fromFile = WaveformAnalyzer.fromPcmFile(pcmFile, sampleRate = 24_000, bucketCount = 500)
        val inMemory = WaveformAnalyzer.compute(samples, 500)
        assertEquals(500, fromFile.size)
        for (i in 0 until 500) {
            assertEquals(inMemory[i].peak, fromFile[i].peak, 0.02f)
            assertEquals(inMemory[i].min, fromFile[i].min, 0.02f)
            assertEquals(inMemory[i].max, fromFile[i].max, 0.02f)
        }
        assertTrue(fromFile.last().peak >= 0f)
        assertFalse(fromFile.isEmpty())
    }
}
