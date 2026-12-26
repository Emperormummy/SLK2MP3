package com.emperormummy.silk.preview

import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Locale

/** 语音源编码类别（能识别格式不代表现有解码器能解码它）。 */
enum class VoiceCodecKind {
    SILK_V3,
    AMR_NB,
    AMR_WB,
    UNKNOWN,
}

/**
 * 文件头与帧扫描得到的源文件信息（全部来自文件头/帧结构，不用文件大小猜时长）。
 *
 * 注意：SILK v3 容器头只包含 `#!SILK_V3`（可加 `0x02` 腾讯前缀），**不存储源采样率**，
 * 现有 JNI 解码接口也不返回内部采样率——因此 [sourceSampleRateHz] 对 SILK 保持 `null`（UI 显示“未知”），
 * 解码后的 PCM 采样率固定由解码器给出（24 kHz），两者在详情面板里分开表述。
 */
data class VoiceHeaderInfo(
    val kind: VoiceCodecKind,
    val formatLabel: String,
    val magicHex: String,
    val magicAscii: String,
    val versionLabel: String,
    val headerBytes: Int,
    val isTencentPrefix: Boolean,
    val sourceSampleRateHz: Int?,
    val channels: Int?,
    /** SILK = 完整语音包数；AMR = 完整 AMR 帧数 */
    val frameOrPacketCount: Long,
    /** 末尾存在被截断的不完整帧（现有 C 解码器同样会在不完整包前停止，完整前缀仍可正常解码） */
    val truncatedTail: Boolean,
    /** AMR 按帧类型精确算出的平均净荷码率（kbps）；SILK 为空（用平均估算码率） */
    val amrPayloadBitrateKbps: Double? = null,
    /** AMR 按时长 = 完整帧数 × 20ms 得出的时长；SILK 在解码后由 PCM 帧数计算 */
    val frameBasedDurationMs: Long? = null,
)

/** 结构化预览错误：所有分支都有用户可读的中文说明，UI 直接展示，不抛异常崩溃。 */
sealed class VoicePreviewError(open val detailText: String) {
    data object EmptyFile : VoicePreviewError("文件为空（0 字节）")
    data class TooShort(val sizeBytes: Long) :
        VoicePreviewError("文件只有 $sizeBytes 字节，不足以容纳完整的语音文件头")

    data class UnknownMagic(val headHex: String) :
        VoicePreviewError("无法识别的文件头魔数（$headHex），不是有效的 SILK v3 或 AMR 文件")

    data object NoFrames :
        VoicePreviewError("文件头之后没有任何完整的语音帧/包，文件内容为空或已损坏")

    data class CorruptPacketLength(val index: Int, val declaredBytes: Int) :
        VoicePreviewError("第 $index 个语音包的声明长度异常（$declaredBytes 字节），文件已损坏")

    data class UnsupportedAmr(
        val formatLabel: String,
        val reason: String,
        val headerInfo: VoiceHeaderInfo? = null,
    ) : VoicePreviewError("无法解码 $formatLabel：$reason")

    data object DecodeEmpty :
        VoicePreviewError("解码器没有产出任何 PCM 数据，文件可能已损坏")

    data class IoFailure(val causeText: String) :
        VoicePreviewError("读取或解码文件失败：$causeText")
}

/** 轻量二值结果容器（纯 JVM，不依赖 Kotlin Result 的内联限制，便于保留具体错误类型）。 */
sealed class Outcome<out T, out E> {
    data class Success<T>(val value: T) : Outcome<T, Nothing>()
    data class Failure<E>(val error: E) : Outcome<Nothing, E>()

    val isSuccess: Boolean get() = this is Success<T>
    fun valueOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): E? = (this as? Failure)?.error
}

/** [VoiceFormatInspector.inspect] 的识别结果。 */
data class VoiceInspection(
    val header: VoiceHeaderInfo,
    /** 当前项目的 native 解码器（SilkCoder / JNIDecoder.c）是否能解码 */
    val decodable: Boolean,
    /** 不可解码时的明确原因（如标准 AMR-NB/WB） */
    val unsupportedReason: String? = null,
)

/**
 * 语音文件识别与容器头/帧扫描（纯 JVM，不引用任何 Android API，可独立单测）。
 *
 * 识别规则与现有工程保持同源：
 * - 解码器 `JNIDecoder.c` 只认 `#!SILK_V3` 和首字节 `0x02` + `#!SILK_V3`（腾讯头）；
 * - AMR 魔数沿用 `OpenWith.kt` 的 `#!AM` 前缀判断并细分 AMR-NB / AMR-WB。
 */
object VoiceFormatInspector {

    val SILK_MAGIC: ByteArray = "#!SILK_V3".toByteArray(Charsets.US_ASCII)
    val AMR_NB_MAGIC: ByteArray =
        byteArrayOf('#'.code.toByte(), '!'.code.toByte(), 'A'.code.toByte(), 'M'.code.toByte(), 'R'.code.toByte(), 0x0A)
    val AMR_WB_MAGIC: ByteArray = "#!AMR-WB\n".toByteArray(Charsets.US_ASCII)

    /**
     * 单包最大允许字节数。native `JNIDecoder.c` 的 payload 缓冲为 1024*5*3 = 15360 字节，
     * 其预读抖动缓冲循环对负数或超大 `int16` 包长不做越界保护就会 `fread`。
     * 这里把合法 SILK 包长限制在 `0..4096`（真实 SILK 包一般 15~400 字节），
     * 从入口杜绝损坏文件把负数/32767 喂给 native `fread`。
     */
    const val MAX_SAFE_SILK_PACKET_BYTES = 4096

    /** AMR 各帧类型（TOC 中 FT = 0..15）的语音净荷比特数（20ms 一帧）。-1 表示非法/保留 FT。 */
    private val AMR_NB_MODE_BITS =
        intArrayOf(95, 103, 118, 134, 148, 159, 204, 244, 39, -1, -1, -1, -1, -1, 0, 0)
    private val AMR_WB_MODE_BITS =
        intArrayOf(132, 177, 253, 285, 317, 365, 397, 461, 477, 40, -1, -1, -1, 0, 0, 0)

    /** 快速只看文件头判定编码类别（先判 AMR-WB 再判 AMR-NB，因为前者以 `#!AMR` 开头）。 */
    fun detectKind(head: ByteArray): VoiceCodecKind {
        if (startsWith(head, AMR_WB_MAGIC)) return VoiceCodecKind.AMR_WB
        if (startsWith(head, AMR_NB_MAGIC)) return VoiceCodecKind.AMR_NB
        if (startsWith(head, SILK_MAGIC)) return VoiceCodecKind.SILK_V3
        if (startsWith(head, byteArrayOf(2.toByte()) + SILK_MAGIC)) return VoiceCodecKind.SILK_V3
        return VoiceCodecKind.UNKNOWN
    }

    /**
     * 从文件流识别并扫描帧结构。在 IO 线程调用，复杂度 O(文件大小) 时间、O(1) 额外内存。
     * 所有解析错误都返回 [Outcome.Failure]，不抛异常。
     */
    fun inspect(input: InputStream, fileSize: Long): Outcome<VoiceInspection, VoicePreviewError> {
        if (fileSize == 0L) return Outcome.Failure(VoicePreviewError.EmptyFile)
        val stream = if (input is BufferedInputStream) input else BufferedInputStream(input)
        stream.mark(64)
        val prefix = ByteArray(12)
        var readTotal = 0
        while (readTotal < prefix.size) {
            val r = stream.read(prefix, readTotal, prefix.size - readTotal)
            if (r < 0) break
            readTotal += r
        }
        stream.reset()
        if (readTotal == 0) return Outcome.Failure(VoicePreviewError.EmptyFile)

        return when (detectKind(prefix)) {
            VoiceCodecKind.SILK_V3 -> inspectSilk(stream, fileSize)
            VoiceCodecKind.AMR_NB, VoiceCodecKind.AMR_WB -> inspectAmr(stream, fileSize, detectKind(prefix))
            VoiceCodecKind.UNKNOWN -> {
                if (readTotal < 6) Outcome.Failure(VoicePreviewError.TooShort(fileSize))
                else Outcome.Failure(VoicePreviewError.UnknownMagic(formatHex(prefix, readTotal)))
            }
        }
    }

    /** 纯函数辅助：把 [ByteArray] 当作完整文件解析（便于单测）。 */
    fun inspectBytes(bytes: ByteArray): Outcome<VoiceInspection, VoicePreviewError> =
        bytes.inputStream().use { inspect(it, bytes.size.toLong()) }

    private fun inspectSilk(stream: InputStream, fileSize: Long): Outcome<VoiceInspection, VoicePreviewError> {
        val first = stream.read()
        if (first < 0) return Outcome.Failure(VoicePreviewError.EmptyFile)
        val tencent = first == 0x02
        val restMagic = if (tencent) SILK_MAGIC else SILK_MAGIC.copyOfRange(1, SILK_MAGIC.size)
        val headerSize = (if (tencent) 1 else 0) + SILK_MAGIC.size
        val buf = ByteArray(restMagic.size)
        if (!readFully(stream, buf, buf.size) || !buf.contentEquals(restMagic)) {
            return Outcome.Failure(VoicePreviewError.UnknownMagic(formatHex(byteArrayOf(first.toByte()) + buf, buf.size + 1)))
        }

        // 逐包扫描：2 字节小端长度 + payload。只统计完整包；末尾不完整部分记录 truncatedTail 后停止。
        var packets = 0L
        var truncated = false
        while (true) {
            val firstByte = stream.read()
            if (firstByte < 0) break
            val secondByte = stream.read()
            if (secondByte < 0) {
                truncated = true
                break
            }
            val n = firstByte or (secondByte shl 8) // 0..65535 无符号视图
            // native 按 SKP_int16 解释，>= 0x8000 会变负数；>4096 也可能撑爆预读缓冲
            if (n >= 0x8000 || n > MAX_SAFE_SILK_PACKET_BYTES) {
                return Outcome.Failure(VoicePreviewError.CorruptPacketLength(packets.toInt() + 1, n))
            }
            val readPayload = skipFully(stream, n.toLong())
            if (readPayload < n.toLong()) {
                truncated = true
                break
            }
            packets++
        }

        if (packets == 0L) return Outcome.Failure(VoicePreviewError.NoFrames)

        val magicBytes = if (tencent) byteArrayOf(2) + SILK_MAGIC else SILK_MAGIC
        val header = VoiceHeaderInfo(
            kind = VoiceCodecKind.SILK_V3,
            formatLabel = if (tencent) "SILK v3（腾讯格式头）" else "SILK v3",
            magicHex = formatHex(magicBytes, magicBytes.size),
            magicAscii = (if (tencent) "\\x02" else "") + "#!SILK_V3",
            versionLabel = "SILK v3",
            headerBytes = headerSize,
            isTencentPrefix = tencent,
            sourceSampleRateHz = null, // SILK v3 头不含内部采样率，不猜测
            channels = 1,
            frameOrPacketCount = packets,
            truncatedTail = truncated,
        )
        return Outcome.Success(VoiceInspection(header = header, decodable = true))
    }

    private fun inspectAmr(
        stream: InputStream,
        fileSize: Long,
        kind: VoiceCodecKind,
    ): Outcome<VoiceInspection, VoicePreviewError> {
        val magic = if (kind == VoiceCodecKind.AMR_WB) AMR_WB_MAGIC else AMR_NB_MAGIC
        val fullBuf = ByteArray(magic.size)
        if (!readFully(stream, fullBuf, fullBuf.size) || !fullBuf.contentEquals(magic)) {
            return Outcome.Failure(VoicePreviewError.TooShort(fileSize))
        }
        val modeBits = if (kind == VoiceCodecKind.AMR_WB) AMR_WB_MODE_BITS else AMR_NB_MODE_BITS

        var frames = 0L
        var speechBitsTotal = 0L
        var truncated = false
        while (true) {
            val toc = stream.read()
            if (toc < 0) break
            val ft = (toc ushr 3) and 0x0F
            val bits = modeBits[ft]
            if (bits < 0) {
                truncated = true
                break
            }
            val speechBytes = (bits + 7) / 8
            val readPayload = skipFully(stream, speechBytes.toLong())
            if (readPayload < speechBytes.toLong()) {
                truncated = true
                break
            }
            frames++
            speechBitsTotal += bits
        }

        val formatLabel = if (kind == VoiceCodecKind.AMR_WB) "AMR-WB" else "AMR-NB"
        if (frames == 0L) return Outcome.Failure(VoicePreviewError.NoFrames)

        val durationMs = frames * 20L
        val bitrateKbps = speechBitsTotal.toDouble() / durationMs.toDouble() // bits / ms = kbit/s

        val header = VoiceHeaderInfo(
            kind = kind,
            formatLabel = formatLabel,
            magicHex = formatHex(magic, magic.size),
            magicAscii = if (kind == VoiceCodecKind.AMR_WB) "#!AMR-WB\\n" else "#!AMR\\n",
            versionLabel = formatLabel,
            headerBytes = magic.size,
            isTencentPrefix = false,
            sourceSampleRateHz = if (kind == VoiceCodecKind.AMR_WB) 16_000 else 8_000,
            channels = 1,
            frameOrPacketCount = frames,
            truncatedTail = truncated,
            amrPayloadBitrateKbps = bitrateKbps,
            frameBasedDurationMs = durationMs,
        )
        return Outcome.Success(
            VoiceInspection(
                header = header,
                decodable = false,
                unsupportedReason = "现有解码器仅支持 SILK v3 编码的语音（本项目的 .amr 文件内容其实也是 SILK）；" +
                    "标准 $formatLabel 文件无法由现有解码器解码和播放，也不支持发送到转码",
            ),
        )
    }

    private fun readFully(stream: InputStream, buffer: ByteArray, length: Int): Boolean {
        var offset = 0
        while (offset < length) {
            val r = stream.read(buffer, offset, length - offset)
            if (r < 0) return false
            offset += r
        }
        return true
    }

    private fun skipFully(stream: InputStream, bytes: Long): Long {
        var remaining = bytes
        val scratch = ByteArray(2048)
        while (remaining > 0L) {
            val toRead = minOf(scratch.size.toLong(), remaining).toInt()
            val r = stream.read(scratch, 0, toRead)
            if (r < 0) break
            remaining -= r
        }
        return bytes - remaining
    }

    private fun startsWith(source: ByteArray, prefix: ByteArray): Boolean {
        if (source.size < prefix.size) return false
        for (i in prefix.indices) if (source[i] != prefix[i]) return false
        return true
    }

    private fun formatHex(bytes: ByteArray, count: Int): String =
        (0 until minOf(count, bytes.size)).joinToString(" ") {
            String.format(Locale.ROOT, "%02X", bytes[it].toInt() and 0xFF)
        }
}

/** 指标计算（纯函数，复杂度 O(1)）。 */
object VoiceMetrics {
    /**
     * SILK 平均估算码率（含容器开销）：文件大小(字节) × 8 / 时长(ms) = kbps（1 kbit = 1000 bit）。
     * 时长 <= 0 时返回 null（不伪造数值）。
     */
    fun estimatedSilkBitrateKbps(sizeBytes: Long, durationMs: Long): Double? =
        if (durationMs > 0L) sizeBytes * 8.0 / durationMs else null

    /** 由 PCM 采样帧数与采样率算精确时长（ms，向下取整到毫秒）。 */
    fun pcmDurationMs(sampleFrames: Long, sampleRate: Int): Long =
        if (sampleRate > 0) sampleFrames * 1000L / sampleRate else 0L

    /** PCM 采样帧数（16-bit 单声道时 PCM 字节数 / 2）。 */
    fun pcmSampleFrames(pcmBytes: Long, bitsPerSample: Int = 16, channels: Int = 1): Long {
        val bytesPerFrame = (bitsPerSample / 8) * channels
        return if (bytesPerFrame > 0) pcmBytes / bytesPerFrame else 0L
    }

    fun formatBitrate(kbps: Double?): String =
        if (kbps == null || kbps <= 0.0 || kbps.isNaN() || kbps.isInfinite()) "未知"
        else String.format(Locale.ROOT, "%.1f kbps", kbps)

    /** 列表/详情短时长：`m:ss`（超 1 小时显示 `h:mm:ss`），未知时 `--:--`。 */
    fun formatShortDuration(ms: Long?): String {
        if (ms == null || ms < 0L) return "--:--"
        val totalSec = (ms + 500L) / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }

    /** 播放器时间：精确到 0.1 秒（`m:ss.d`），跟随 PCM 帧位置更新。 */
    fun formatPlayerTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val tenths = (safe + 50L) / 100L
        val seconds = tenths / 10L
        val tenth = tenths % 10L
        val minutes = seconds / 60L
        val sec = seconds % 60L
        return String.format(Locale.ROOT, "%d:%02d.%d", minutes, sec, tenth)
    }

    fun sampleFramesText(frames: Long?): String =
        frames?.let { "$it 采样帧" } ?: "未知（未解码）"
}
