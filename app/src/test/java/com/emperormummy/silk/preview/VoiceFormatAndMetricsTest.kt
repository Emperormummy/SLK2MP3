package com.emperormummy.silk.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 文件头魔数识别、SILK 包长度边界保护、AMR 帧类型解析与码率/时长估算单测。
 * 所有样本字节均由程序合成，不引入外部版权不明音频文件。
 */
class VoiceFormatAndMetricsTest {

    private fun silkFile(tencent: Boolean, packets: Int, payloadBytes: Int = 40): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        if (tencent) out.write(0x02)
        out.write("#!SILK_V3".toByteArray(Charsets.US_ASCII))
        repeat(packets) {
            out.write(payloadBytes and 0xFF)
            out.write((payloadBytes shr 8) and 0xFF)
            out.write(ByteArray(payloadBytes) { (it % 100).toByte() })
        }
        return out.toByteArray()
    }

    @Test
    fun `standard silk v3 header and packets are recognized as decodable`() {
        val bytes = silkFile(tencent = false, packets = 12, payloadBytes = 60)
        val res = VoiceFormatInspector.inspectBytes(bytes)
        assertTrue(res.isSuccess)
        val h = res.valueOrNull()!!.header
        assertEquals(VoiceCodecKind.SILK_V3, h.kind)
        assertEquals(9, h.headerBytes)
        assertFalse(h.isTencentPrefix)
        assertEquals(12L, h.frameOrPacketCount)
        assertEquals("#!SILK_V3", h.magicAscii)
        assertTrue(res.valueOrNull()!!.decodable)
        // SILK 头不含源采样率：必须保持未知（null），不能猜测 8/16kHz
        assertNull(h.sourceSampleRateHz)
        assertEquals(1, h.channels)
    }

    @Test
    fun `tencent 0x02 silk header is recognized with 10 byte header`() {
        val bytes = silkFile(tencent = true, packets = 8)
        val res = VoiceFormatInspector.inspectBytes(bytes)
        assertTrue(res.isSuccess)
        val v = res.valueOrNull()!!
        assertTrue(v.decodable)
        assertTrue(v.header.isTencentPrefix)
        assertEquals(10, v.header.headerBytes)
        assertEquals("\\x02#!SILK_V3", v.header.magicAscii)
        assertTrue(v.header.magicHex.startsWith("02 23 21 53 49 4C 4B"))
    }

    @Test
    fun `empty and too short and unknown magic files produce structured errors without throwing`() {
        assertEquals(VoicePreviewError.EmptyFile, VoiceFormatInspector.inspectBytes(byteArrayOf()).errorOrNull())
        val short = VoiceFormatInspector.inspectBytes(byteArrayOf(0x02, 0x23)).errorOrNull()
        assertTrue(short is VoicePreviewError.TooShort)

        val garbage = "NOT_SILK_HEADER_DATA".toByteArray(Charsets.US_ASCII)
        val unk = VoiceFormatInspector.inspectBytes(garbage).errorOrNull()
        assertTrue(unk is VoicePreviewError.UnknownMagic)
    }

    @Test
    fun `header without packets and corrupt packet lengths are rejected before native decode`() {
        val headerOnly = "#!SILK_V3".toByteArray(Charsets.US_ASCII)
        assertEquals(VoicePreviewError.NoFrames, VoiceFormatInspector.inspectBytes(headerOnly).errorOrNull())

        // int16 负数视图：0xFFFF（在 C 里就是 nBytes = -1，预读循环会直接 fread 溢出）
        val negativeLen = byteArrayOf('#'.code.toByte(), '!'.code.toByte(), 'S'.code.toByte(), 'I'.code.toByte(),
            'L'.code.toByte(), 'K'.code.toByte(), '_'.code.toByte(), 'V'.code.toByte(), '3'.code.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val errNeg = VoiceFormatInspector.inspectBytes(negativeLen).errorOrNull()
        assertTrue(errNeg is VoicePreviewError.CorruptPacketLength)
        assertEquals(65535, (errNeg as VoicePreviewError.CorruptPacketLength).declaredBytes)

        // 超安全上限（5000 > 4096），即便为正数也不允许喂给 native 15360B 预读缓冲
        val tooBig = "#!SILK_V3".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x88.toByte(), 0x13) + ByteArray(5000)
        assertTrue(VoiceFormatInspector.inspectBytes(tooBig).errorOrNull() is VoicePreviewError.CorruptPacketLength)
    }

    @Test
    fun `truncated trailing packet keeps complete prefix decodable and marks truncatedTail`() {
        val complete = silkFile(tencent = false, packets = 3, payloadBytes = 20)
        val truncated = complete + byteArrayOf(30, 0, 1, 2) // 第 4 包声明 30 字节但只有 2 字节
        val res = VoiceFormatInspector.inspectBytes(truncated)
        assertTrue(res.isSuccess)
        val h = res.valueOrNull()!!.header
        assertEquals(3L, h.frameOrPacketCount)
        assertTrue(h.truncatedTail)
    }

    @Test
    fun `standard AMR NB and AMR WB are parsed from frame types but marked not decodable`() {
        // AMR-NB：100 帧 FT=7（12.2 kbps，244 bit = 31 speech bytes），TOC = (7 shl 3) = 0x38
        val nbOut = java.io.ByteArrayOutputStream()
        nbOut.write("#!AMR\n".toByteArray(Charsets.US_ASCII))
        repeat(100) {
            nbOut.write(0x38)
            nbOut.write(ByteArray(31) { 0x5A })
        }
        val nb = VoiceFormatInspector.inspectBytes(nbOut.toByteArray())
        assertTrue(nb.isSuccess)
        val nbInfo = nb.valueOrNull()!!
        assertFalse(nbInfo.decodable)
        assertNotNull(nbInfo.unsupportedReason)
        assertEquals(VoiceCodecKind.AMR_NB, nbInfo.header.kind)
        assertEquals(8_000, nbInfo.header.sourceSampleRateHz)
        assertEquals(100L, nbInfo.header.frameOrPacketCount)
        assertEquals(2_000L, nbInfo.header.frameBasedDurationMs)
        assertTrue(abs(12.2 - nbInfo.header.amrPayloadBitrateKbps!!) < 1e-6)

        // AMR-WB：50 帧 FT=0（6.6 kbps，132 bit → 17 speech bytes），FT=0 的 TOC 首字节是 0x00
        val wbOut = java.io.ByteArrayOutputStream()
        wbOut.write("#!AMR-WB\n".toByteArray(Charsets.US_ASCII))
        repeat(50) {
            wbOut.write(0x00)
            wbOut.write(ByteArray(17))
        }
        val wb = VoiceFormatInspector.inspectBytes(wbOut.toByteArray())
        assertTrue(wb.isSuccess)
        val wbInfo = wb.valueOrNull()!!
        assertFalse(wbInfo.decodable) // 注意：#!AMR-WB 也以 #!AMR 开头，必须先匹配 WB，否则会误判成 NB 解析错位
        assertEquals(VoiceCodecKind.AMR_WB, wbInfo.header.kind)
        assertEquals(16_000, wbInfo.header.sourceSampleRateHz)
        assertEquals(1_000L, wbInfo.header.frameBasedDurationMs)
        assertEquals(50L, wbInfo.header.frameOrPacketCount)
        assertTrue(abs(6.6 - wbInfo.header.amrPayloadBitrateKbps!!) < 1e-6)
    }

    @Test
    fun `bitrate and duration formulas match PCM frame math and handle zero duration`() {
        // 12000 字节 × 8 bit / 2000 ms = 48 kbit/s
        assertEquals(48.0, VoiceMetrics.estimatedSilkBitrateKbps(12_000L, 2_000L)!!, 1e-9)
        assertNull(VoiceMetrics.estimatedSilkBitrateKbps(12_000L, 0L))
        assertNull(VoiceMetrics.estimatedSilkBitrateKbps(12_000L, -5L))
        assertEquals(2_000L, VoiceMetrics.pcmDurationMs(48_000L, 24_000))
        assertEquals(48_000L, VoiceMetrics.pcmSampleFrames(96_000L, 16, 1))
        assertEquals("1:05", VoiceMetrics.formatShortDuration(65_000L))
        assertEquals("--:--", VoiceMetrics.formatShortDuration(null))
        assertEquals("0:01.2", VoiceMetrics.formatPlayerTime(1_200L))
    }
}
