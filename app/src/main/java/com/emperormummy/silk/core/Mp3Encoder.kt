package com.emperormummy.silk.core

import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * 用 LAME 的纯 Java 移植（jump3r）把 16-bit 小端 PCM 压成 MP3。
 *
 * 为什么不用 MediaCodec：Android 的**强制**编码器清单里没有 MP3，
 * `audio/mpeg` 编码器只在极少数机型上存在，依赖它会在大面积设备上直接失败。
 * jump3r 是 LAME 3.98 的 JVM 移植，纯字节码、不需要任何 `.so`，
 * 因此完全不触碰项目的 native 层（`libsilk.so` / CMake / JNI 一行不动）。
 *
 * 只暴露低层 `Lame`（不碰它自带的 `LameEncoder`，那个类依赖桌面 JDK 的
 * `javax.sound.sampled`，Android 上没有）。
 */
internal class Mp3Encoder(
    private val sampleRate: Int,
    private val channels: Int,
) {

    private val lame = Lame()
    private var flags: LameGlobalFlags? = null

    /** 每帧 1152 个样本；按 8 帧一批喂进去，足够摊薄 JNI 外的调用开销 */
    private val samplesPerChunk = 1152 * 8
    private val pcmBytes = samplesPerChunk * channels * 2
    private var mp3Buffer = ByteArray(samplesPerChunk * 2 + 8192)

    private var left = IntArray(samplesPerChunk)
    private var right = IntArray(samplesPerChunk)

    /** 当前输入采样率下 MPEG Layer III 允许的最高码率 */
    private val bitrateKbps: Int = when {
        sampleRate >= 32_000 -> 320   // MPEG-1
        sampleRate >= 16_000 -> 160   // MPEG-2
        else -> 64                    // MPEG-2.5
    }

    fun open() {
        // ---- 与 jump3r 自带的 LameEncoder 完全一致的模块装配（缺一个都会 NPE） ----
        val ga = GainAnalysis()
        val bs = BitStream()
        val presets = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val reservoir = Reservoir()
        val takehiro = Takehiro()
        val gaud = GetAudio()
        val parse = Parse()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        lame.setModules(ga, bs, presets, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        presets.setModules(lame)
        qu.setModules(bs, reservoir, qupvt, takehiro)
        qupvt.setModules(takehiro, reservoir, lame.enc.psy)
        reservoir.setModules(bs)
        takehiro.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, presets)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val gfp = lame.lame_init()
        gfp.num_channels = channels
        gfp.in_samplerate = sampleRate
        // 不重采样：Silk 解出来是什么采样率就按什么采样率封 MP3
        gfp.out_samplerate = sampleRate
        gfp.mode = if (channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        // CBR + 该采样率允许的最高码率：容器时长精确，也不会因为 VBR 头缺失被播放器误判
        gfp.VBR = VbrMode.vbr_off
        gfp.brate = bitrateKbps
        // 0 = 最慢、质量最好的量化/心理声学搜索
        gfp.quality = 0
        gfp.bWriteVbrTag = false
        gfp.write_id3tag_automatic = false

        val rc = lame.lame_init_params(gfp)
        if (rc < 0) {
            lame.lame_close(gfp)
            throw IllegalStateException("MP3 编码器初始化失败（LAME 返回 $rc）")
        }
        flags = gfp
    }

    /**
     * 把 [pcm] 中 [length] 字节（16-bit 小端、交错声道）编码后写入 [out]。
     * 返回值仅供调用方推进进度，不表示任何格式信息。
     */
    fun encodeChunk(pcm: ByteArray, length: Int, out: OutputStream) {
        val gfp = flags ?: throw IllegalStateException("MP3 编码器尚未初始化")
        var offset = 0
        while (offset < length) {
            val bytes = minOf(pcmBytes, length - offset)
            val frameCount = bytes / (2 * channels)
            if (frameCount == 0) break

            if (channels == 1) {
                for (i in 0 until frameCount) {
                    left[i] = readSample(pcm, offset + i * 2) shl 16
                }
                right = left
            } else {
                for (i in 0 until frameCount) {
                    val base = offset + i * 4
                    left[i] = readSample(pcm, base) shl 16
                    right[i] = readSample(pcm, base + 2) shl 16
                }
            }

            val written = lame.lame_encode_buffer_int(
                gfp, left, right, frameCount, mp3Buffer, 0, mp3Buffer.size,
            )
            if (written < 0) throw IllegalStateException("MP3 编码失败（LAME 返回 $written）")
            if (written > 0) out.write(mp3Buffer, 0, written)
            offset += bytes
        }
    }

    /** 冲出编码器内部缓冲的最后一帧。 */
    fun flush(out: OutputStream) {
        val gfp = flags ?: return
        var guard = 0
        while (guard++ < 16) {
            val written = lame.lame_encode_flush(gfp, mp3Buffer, 0, mp3Buffer.size)
            if (written <= 0) break
            out.write(mp3Buffer, 0, written)
        }
    }

    fun close() {
        flags?.let { lame.lame_close(it) }
        flags = null
    }

    /** 16-bit 小端、带符号。 */
    private fun readSample(data: ByteArray, index: Int): Int {
        val lo = data[index].toInt() and 0xFF
        val hi = data[index + 1].toInt()   // 负数保持符号位，等价于 short 再提升
        return (hi shl 8) or lo
    }

    companion object {
        /**
         * PCM 文件 → MP3 文件。
         *
         * @param onProgress 0..1，按已处理字节推进
         */
        fun encodePcmFile(
            pcmFile: File,
            target: File,
            sampleRate: Int,
            channels: Int,
            onProgress: (Float) -> Unit = {},
        ) {
            val encoder = Mp3Encoder(sampleRate, channels)
            encoder.open()
            try {
                pcmFile.inputStream().buffered(64 * 1024).use { input ->
                    FileOutputStream(target).buffered(64 * 1024).use { output ->
                        val total = pcmFile.length().coerceAtLeast(1L)
                        var done = 0L
                        val buffer = ByteArray(encoder.pcmBytes)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            encoder.encodeChunk(buffer, read, output)
                            done += read
                            onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                        encoder.flush(output)
                    }
                }
            } finally {
                encoder.close()
            }
        }
    }
}
