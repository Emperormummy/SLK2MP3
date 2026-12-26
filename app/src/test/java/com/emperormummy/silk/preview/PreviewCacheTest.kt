package com.emperormummy.silk.preview

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 缓存键敏感性、sidecar 防采样率错配与 LRU 淘汰单测（纯 JVM）。 */
class PreviewCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `cache key depends on every required dimension`() {
        val base = PreviewCacheKey.compute("content://a/1", 100L, 200L, "v1", 24_000, 1)
        assertEquals(64, base.length)
        assertEquals(base, PreviewCacheKey.compute("content://a/1", 100L, 200L, "v1", 24_000, 1))

        assertNotEquals(base, PreviewCacheKey.compute("content://a/2", 100L, 200L, "v1", 24_000, 1))
        assertNotEquals(base, PreviewCacheKey.compute("content://a/1", 101L, 200L, "v1", 24_000, 1))
        assertNotEquals(base, PreviewCacheKey.compute("content://a/1", 100L, 201L, "v1", 24_000, 1))
        assertNotEquals(base, PreviewCacheKey.compute("content://a/1", 100L, 200L, "v2", 24_000, 1))
        assertNotEquals(base, PreviewCacheKey.compute("content://a/1", 100L, 200L, "v1", 16_000, 1))
        assertNotEquals(base, PreviewCacheKey.compute("content://a/1", 100L, 200L, "v1", 24_000, 2))
    }

    @Test
    fun `sidecar roundtrip and mismatched pcm length or sample metadata invalidates cache`() {
        val root = tmp.newFolder("cache_root")
        val cache = PreviewCache(root)
        val key = "a".repeat(64)

        val tempPcm = cache.newTempPcmFile()
        tempPcm.writeBytes(ByteArray(4_800)) // 2400 帧 * 2 字节
        val sidecar = PcmSidecar(
            sampleRate = 24_000, channels = 1, bitsPerSample = 16,
            sampleFrames = 2_400L, pcmBytes = 4_800L,
            sourceSizeBytes = 800L, sourceMtime = 12345L,
            decoderVersion = PreviewDecoderSpec.DECODER_VERSION,
        )
        cache.commitPcm(key, tempPcm, sidecar)
        assertTrue(tempPcm.exists().not()) // 已原子移动
        assertFalse(tempPcm.exists())
        assertNotNull(cache.readPcmSidecar(key))
        assertEquals(24_000, cache.readPcmSidecar(key)!!.sampleRate)

        // 模拟 PCM 被截断（字节数与 sidecar 不一致）→ 判无效并清除缓存对
        cache.pcmFile(key).writeBytes(ByteArray(100))
        assertNull(cache.readPcmSidecar(key))
        assertFalse(cache.pcmMetaFile(key).exists())

        // 模拟 sidecar 声称帧数与实际文件字节数不符（采样帧错配）→ 拒绝使用
        cache.commitPcm(key, cache.newTempPcmFile().apply { writeBytes(ByteArray(4_800)) }, sidecar)
        val metaFile = cache.pcmMetaFile(key)
        val text = metaFile.readText().replace("sampleFrames=2400", "sampleFrames=9999")
        metaFile.writeText(text)
        assertNull(cache.readPcmSidecar(key))
    }

    @Test
    fun `waveform cache roundtrip and corrupted binary are handled`() {
        val cache = PreviewCache(tmp.newFolder("c2"))
        val key = "b".repeat(64)
        val buckets = listOf(WaveBucket(-0.5f, 0.5f, 0.5f, 0.25f), WaveBucket(0f, 1f, 1f, 0.8f))
        cache.saveWaveform(key, 24_000, 4_800L, buckets)
        val read = cache.readWaveform(key)
        assertNotNull(read)
        assertEquals(2, read!!.size)
        assertEquals(0.5f, read[0].peak, 1e-6f)

        // 截断损坏文件 → 返回 null 不崩溃
        cache.waveformFile(key).writeBytes(ByteArray(10))
        assertNull(cache.readWaveform(key))
    }

    @Test
    fun `LRU eviction respects byte cap and never evicts protected in-use keys`() {
        val clock = AtomicLong(1_000L)
        val cache = PreviewCache(
            cacheRoot = tmp.newFolder("lru"),
            maxPcmBytes = 5_000L, // 允许最多 2 个 2000B 文件
            maxWaveBytes = 10_000L,
            clock = { clock.get() },
        )
        fun put(keyChar: String) {
            val t = cache.newTempPcmFile()
            t.writeBytes(ByteArray(2_000))
            cache.commitPcm(
                keyChar, t,
                PcmSidecar(24_000, 1, 16, 1_000L, 2_000L, 10L, 10L, PreviewDecoderSpec.DECODER_VERSION),
            )
            // sidecar 不重复写 sampleFrames 校验问题，但每写一次推进时钟确保 LRU 新旧顺序确定
            clock.addAndGet(10_000L)
        }
        put("a")
        put("b")
        put("c")
        // 显式写死 mtime，消除不同文件系统时间分辨率差异
        cache.pcmFile("a").setLastModified(1_000L)
        cache.pcmFile("b").setLastModified(2_000L)
        cache.pcmFile("c").setLastModified(3_000L)

        // 保护最老的 "a"，LRU 应淘汰次老的 "b"，保留 "a" 与最新的 "c"
        cache.pruneLru(protectedKeys = setOf("a"))
        assertTrue(cache.pcmFile("a").exists())
        assertFalse(cache.pcmFile("b").exists())
        assertFalse(cache.pcmMetaFile("b").exists())
        assertTrue(cache.pcmFile("c").exists())
    }

    private fun sampleHeader() = VoiceHeaderInfo(
        kind = VoiceCodecKind.SILK_V3,
        formatLabel = "SILK v3",
        magicHex = "232153494C4B5F5633",
        magicAscii = "#!SILK_V3",
        versionLabel = "SILK v3",
        headerBytes = 9,
        isTencentPrefix = false,
        sourceSampleRateHz = null,
        channels = 1,
        frameOrPacketCount = 128L,
        truncatedTail = false,
    )

    @Test
    fun `header info roundtrip and invalidation lifecycle`() {
        val cache = PreviewCache(tmp.newFolder("hdr_cache"))
        val key = "d".repeat(64)
        val pcmTmp = cache.newTempPcmFile().apply { writeBytes(ByteArray(4_800)) }
        cache.commitPcm(
            key, pcmTmp,
            PcmSidecar(24_000, 1, 16, 2_400L, 4_800L, 500L, 1_000L, PreviewDecoderSpec.DECODER_VERSION),
        )
        // 只有 sidecar 没有 .hdr 时读不到头信息（触发上层安全回退）
        assertNull(cache.readHeaderInfo(key))

        val header = sampleHeader()
        cache.saveHeaderInfo(key, header)
        assertEquals(header, cache.readHeaderInfo(key))

        // 损坏的 .hdr 不抛异常，安全返回 null
        File(cache.pcmMetaFile(key).parentFile, "$key.hdr").writeText("corrupted")
        assertNull(cache.readHeaderInfo(key))

        cache.saveHeaderInfo(key, header)
        cache.invalidatePcm(key)
        assertNull(cache.readHeaderInfo(key))
        assertFalse(cache.pcmFile(key).exists())
    }

    @Test
    fun `peekCachedPcm hits without touching source file and falls back safely when header missing`() = kotlinx.coroutines.test.runTest {
        val cache = PreviewCache(tmp.newFolder("peek_cache"))
        val repo = PreviewPcmRepository(
            cache,
            object : VoicePcmDecoder {
                override fun decodeToPcm(inputSilkFile: java.io.File, outputPcmFile: java.io.File) {
                    error("命中极速路径时绝不能调用解码器")
                }
            },
        )
        val key = PreviewCacheKey.compute("content://a/x", 500L, 1_000L, PreviewDecoderSpec.DECODER_VERSION, 24_000, 1)
        val pcmTmp = cache.newTempPcmFile().apply { writeBytes(ByteArray(4_800)) }
        cache.commitPcm(
            key, pcmTmp,
            PcmSidecar(24_000, 1, 16, 2_400L, 4_800L, 500L, 1_000L, PreviewDecoderSpec.DECODER_VERSION),
        )
        // 只有 PCM sidecar（例如旧版本缓存）：peek 返回 null，由完整路径回退处理
        assertNull(repo.peekCachedPcm(key))

        cache.saveHeaderInfo(key, sampleHeader())
        val hit = repo.peekCachedPcm(key)
        assertNotNull(hit)
        assertTrue(hit!!.fromCache)
        assertEquals(2_400L, hit.sidecar.sampleFrames)
        assertEquals("#!SILK_V3", hit.headerInfo.magicAscii)
        assertTrue(hit.pcmFile.isFile)
    }
}
