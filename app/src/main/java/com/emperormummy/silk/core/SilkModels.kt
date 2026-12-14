package com.emperormummy.silk.core

import android.net.Uri

/** 用户在系统文件选择器里挑中的文件。 */
data class PickedFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
) {
    val sizeText: String get() = OutputItem.formatSize(sizeBytes)

    /** 去掉扩展名后的名字，用作输出文件名 */
    val baseName: String
        get() = name.substringBeforeLast('.', name).ifBlank { "output" }
}

/**
 * 编码产物格式。
 *
 * [AMR] 与 [SLK] 的**文件内容完全一致**，只是扩展名不同：
 * 一些播放器 / 语音识别工具只认 `.amr` 后缀，但内部同样能读 Silk 流，
 * 所以这里只改落盘时的后缀，编码参数一个都不动。
 */
enum class OutputFormat(val extension: String, val label: String, val description: String) {
    SLK(extension = "slk", label = ".slk", description = "标准 Silk 扩展名"),
    AMR(extension = "amr", label = ".amr", description = "内容与 .slk 完全相同，仅后缀不同"),
    ;

    companion object {
        val ALL: List<OutputFormat> = entries.toList()
    }
}

/**
 * 解码产物的音频格式。
 *
 * [WAV] 是「零损失」选项：把 native 解出来的 PCM 直接封上 44 字节的 WAV 头，
 * 一个采样都不改；[MP3] 则用 LAME 重新压缩一遍，体积小、任何播放器都能放。
 */
enum class AudioOutputFormat(
    val extension: String,
    val label: String,
    val description: String,
) {
    WAV(
        extension = "wav",
        label = "WAV",
        description = "无损：直接封装解码出的 PCM，音量与波形完全不变",
    ),
    MP3(
        extension = "mp3",
        label = "MP3",
        description = "LAME 编码，取该采样率允许的最高码率（24 kHz 语音源为 160 kbps CBR）",
    ),
    ;

    companion object {
        val ALL: List<AudioOutputFormat> = entries.toList()
    }
}

/** 解码流水线的阶段，用于给 UI 一个"现在在干什么"的语义。 */
enum class DecodeStage(val label: String) {
    Preparing("正在读取文件"),
    Decoding("正在解码 Silk → PCM"),
    Wrapping("正在封装 WAV"),
    Encoding("正在编码 MP3"),
}

/** 编码流水线的阶段。 */
enum class EncodeStage(val label: String) {
    Reading("正在读取音频"),
    Decoding("正在解析音频为 PCM"),
    Encoding("正在编码为 Silk"),
}

/** 编码参数（采样率 / 比特率 / 是否腾讯格式 / 输出后缀）。 */
data class EncodeOptions(
    val sampleRate: Int = 24_000,
    val bitRate: Int = 25_000,
    val tencent: Boolean = true,
    val format: OutputFormat = OutputFormat.SLK,
) {
    /** 实际落盘用的扩展名。 */
    val extension: String get() = format.extension

    companion object {
        val SAMPLE_RATES = intArrayOf(8_000, 12_000, 16_000, 24_000, 48_000)
        val BIT_RATES = intArrayOf(10_000, 15_000, 20_000, 25_000, 30_000, 40_000)
    }
}

/** 批量队列里单个文件的状态。 */
enum class BatchStatus { Pending, Running, Success, Failed }

/**
 * 批量转换队列中的一项。
 *
 * 因为解码与编码的队列展示完全同构，这里用一个类型同时服务两条流水线，
 * 界面上只需要按 [status] 上色即可。
 */
data class BatchTask(
    val id: Long,
    val file: PickedFile,
    val status: BatchStatus = BatchStatus.Pending,
    /** 当前文件的进度（0..1），未知时为空（JNI/MediaCodec 阶段无法细分） */
    val progress: Float? = null,
    val stage: String? = null,
    /** 失败原因或成功产物的显示名 */
    val message: String? = null,
    val output: OutputItem? = null,
)

/** 统一的结果类型：成功带产物，失败带可展示的原因。 */
sealed interface CodecResult {
    data class Success(val output: OutputItem) : CodecResult
    data class Failure(val message: String) : CodecResult
}
