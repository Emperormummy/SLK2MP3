package com.emperormummy.silk.preview

import com.xmoieo.silk.SilkCoder
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * 预览解码接口（纯 `java.io.File` 入参/出参，便于用 fake 替换做单测）。
 * 实现类只负责“把 SILK 源文件解码为 16-bit LE 单声道 24kHz PCM”，不负责缓存入库策略。
 */
interface VoicePcmDecoder {
    /**
     * 阻塞式把 [inputSilkFile] 解码到 [outputPcmFile]（后者必须已存在为 0 长度临时文件或不存在）。
     * 调用前已通过 [VoiceFormatInspector] 校验过魔数和包结构；实现内部仍做安全防御。
     */
    fun decodeToPcm(inputSilkFile: File, outputPcmFile: File)
}

/**
 * 复用项目现有 SILK 解码器 [SilkCoder.decode] 的实现。
 *
 * 不重写解码算法、不修改 native 参数：固定调用与 `SilkCodec.decodeToAudio` 完全相同的
 * `SilkCoder.decode(sourcePath, destPath)`（默认 `24000Hz` / `loss=0`）。
 */
class SilkJniVoiceDecoder : VoicePcmDecoder {
    override fun decodeToPcm(inputSilkFile: File, outputPcmFile: File) {
        SilkCoder.decode(inputSilkFile.absolutePath, outputPcmFile.absolutePath)
    }
}

/**
 * 预览用 PCM 缓存解码器：协调「URI 本地暂存 → 魔数/帧扫描 → 缓存查询 → JNI 解码 → sidecar 入库」。
 *
 * 整个类公开方法都在 [Dispatchers.IO] 执行；遵循协程取消（`ensureActive`），
 * 取消/失败时保证清理临时输入与半截 PCM，绝不会污染有效缓存或转换输出目录。
 */
class PreviewPcmRepository(
    private val cache: PreviewCache,
    private val decoder: VoicePcmDecoder,
) {
    data class CachedPcm(
        val pcmFile: File,
        val sidecar: PcmSidecar,
        val fromCache: Boolean,
        val headerInfo: VoiceHeaderInfo,
    )

    /**
     * 磁盘缓存极速查询：仅凭 [key] 查已入库的 PCM sidecar 与头信息 `.hdr`。
     *
     * 命中时**不需要**源文件的本地副本、不读源文件帧、不执行 JNI 解码；
     * 复杂度 O(1) 次小文件读取。sidecar 校验失败或老缓存缺少 `.hdr` 时返回 null，由调用方回退完整路径。
     */
    suspend fun peekCachedPcm(key: String): CachedPcm? = withContext(Dispatchers.IO) {
        val sidecar = cache.readPcmSidecar(key) ?: return@withContext null
        val header = cache.readHeaderInfo(key) ?: return@withContext null
        CachedPcm(
            pcmFile = cache.pcmFile(key),
            sidecar = sidecar,
            fromCache = true,
            headerInfo = header,
        )
    }

    /**
     * 为 [localInputFile]（已拷入本机临时目录的文件）取得可播放 PCM（优先复用缓存）。
     *
     * 返回 [Outcome.Success] 时 [CachedPcm.pcmFile] 一定存在且非空、sidecar 已校验。
     */
    suspend fun obtainPcm(
        key: String,
        localInputFile: File,
        sourceSizeBytes: Long,
        sourceMtime: Long,
        onStage: (progress: Float?, label: String) -> Unit,
    ): Outcome<CachedPcm, VoicePreviewError> = withContext(Dispatchers.IO) {
        try {
            coroutineContext.ensureActive()
            val sidecarCached = cache.readPcmSidecar(key)
            // 波形与播放共用同一份 PCM；命中缓存时仍需 header 元信息用于详情面板展示，
            // 但本地输入文件已拷好，重新扫描帧结构很快（O(文件大小) 顺序读，不解码 PCM）。
            onStage(0.05f, "正在读取语音文件头与帧信息…")
            val inspection = localInputFile.inputStream().use { stream ->
                VoiceFormatInspector.inspect(stream, localInputFile.length())
            }
            val header = when (inspection) {
                is Outcome.Success -> inspection.value.header
                is Outcome.Failure -> return@withContext Outcome.Failure(inspection.error)
            }

            val inspectionValue = (inspection as Outcome.Success).value
            if (!inspectionValue.decodable) {
                return@withContext Outcome.Failure(
                    VoicePreviewError.UnsupportedAmr(
                        formatLabel = header.formatLabel,
                        reason = inspectionValue.unsupportedReason ?: "当前解码器不支持此格式",
                        headerInfo = header,
                    ),
                )
            }

            if (sidecarCached != null) {
                val pcmFile = cache.pcmFile(key)
                cache.saveHeaderInfo(key, header) // 兼容老缓存补齐 .hdr，下次走 peekCachedPcm 极速路径
                onStage(0.45f, "已命中 PCM 缓存，正在生成波形…")
                return@withContext Outcome.Success(
                    CachedPcm(
                        pcmFile = pcmFile,
                        sidecar = sidecarCached,
                        fromCache = true,
                        headerInfo = header,
                    ),
                )
            }

            onStage(0.3f, "正在解码 SILK 语音为 PCM…")
            coroutineContext.ensureActive()
            val pcmTemp = cache.newTempPcmFile()
            try {
                try {
                    decoder.decodeToPcm(localInputFile, pcmTemp)
                } catch (t: Throwable) {
                    return@withContext Outcome.Failure(
                        VoicePreviewError.IoFailure(t.message ?: t.javaClass.simpleName),
                    )
                }
                // JNI 为同步阻塞解码，取消请求会在它返回后的第一时间被响应
                coroutineContext.ensureActive()
                if (!pcmTemp.exists() || pcmTemp.length() <= 0L || pcmTemp.length() % 2L != 0L) {
                    return@withContext Outcome.Failure(VoicePreviewError.DecodeEmpty)
                }
                val pcmBytes = pcmTemp.length()
                val sidecar = PcmSidecar(
                    sampleRate = PreviewDecoderSpec.DECODE_SAMPLE_RATE,
                    channels = PreviewDecoderSpec.DECODE_CHANNELS,
                    bitsPerSample = PreviewDecoderSpec.PCM_BITS_PER_SAMPLE,
                    sampleFrames = VoiceMetrics.pcmSampleFrames(pcmBytes, PreviewDecoderSpec.PCM_BITS_PER_SAMPLE, PreviewDecoderSpec.DECODE_CHANNELS),
                    pcmBytes = pcmBytes,
                    sourceSizeBytes = sourceSizeBytes,
                    sourceMtime = sourceMtime,
                    decoderVersion = PreviewDecoderSpec.DECODER_VERSION,
                )
                val finalFile = cache.commitPcm(key, pcmTemp, sidecar)
                cache.saveHeaderInfo(key, header)
                onStage(0.5f, "解码完成，正在分析波形峰值…")
                Outcome.Success(
                    CachedPcm(
                        pcmFile = finalFile,
                        sidecar = sidecar,
                        fromCache = false,
                        headerInfo = header,
                    ),
                )
            } finally {
                // commitPcm 已把 pcmTemp 原子移动走；若中途取消或失败，pcmTemp 仍存在则删除
                pcmTemp.delete()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Outcome.Failure(VoicePreviewError.IoFailure(t.message ?: t.javaClass.simpleName))
        }
    }
}
