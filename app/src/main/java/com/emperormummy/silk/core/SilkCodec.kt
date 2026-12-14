package com.emperormummy.silk.core

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
// JNI 符号按 `Java_com_xmoieo_silk_SilkCoder_*` 静态绑定（C 侧不改），因此这个类保持在旧包名
import com.xmoieo.silk.SilkCoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.coroutineContext

/**
 * 音频转换的**唯一**业务入口。
 *
 * 设计要点：
 * 1. 所有耗时操作都在 [Dispatchers.IO] 上执行，调用方（ViewModel）不需要关心线程；
 * 2. 这里只是**调用** [SilkCoder]（JNI），绝不改动 native 侧任何实现；
 * 3. 每个阶段通过回调把进度抛给上层，UI 变成了纯粹的状态渲染；
 * 4. 协程取消（用户中途退出页面）会在阶段边界与拷贝循环里被响应，临时文件总会清理。
 */
class SilkCodec(private val context: Context) {

    // ---------------------------------------------------------------- 文件信息

    /** 读取系统文件选择器返回的 Uri 的显示名与大小。 */
    suspend fun describe(uri: Uri): PickedFile = withContext(Dispatchers.IO) { describeBlocking(uri) }

    /**
     * 批量读取多个 Uri 的元信息（多选后一次性入队）。
     * 单个文件读取失败不会影响其它文件，失败的名字会退化成一个占位名。
     */
    suspend fun describeAll(uris: List<Uri>): List<PickedFile> = withContext(Dispatchers.IO) {
        uris.map { describeBlocking(it) }
    }

    private fun describeBlocking(uri: Uri): PickedFile {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "未命名文件"
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        name = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
        }
        return PickedFile(uri = uri, name = name, sizeBytes = size)
    }

    /**
     * 把一个用 SAF 选中的**文件夹**递归展开成文件列表。
     *
     * 只保留扩展名命中 [extensions] 的普通文件，跳过隐藏文件/目录，
     * 并且限制递归深度与数量，避免误选整个存储根目录时把界面卡死。
     */
    suspend fun listTreeFiles(
        treeUri: Uri,
        extensions: Set<String>,
        maxFiles: Int = 800,
        maxDepth: Int = 6,
    ): List<PickedFile> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val collected = ArrayList<PickedFile>()
        val seen = HashSet<String>()

        fun walk(dir: DocumentFile, depth: Int) {
            if (depth > maxDepth || collected.size >= maxFiles) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children) {
                if (collected.size >= maxFiles) return
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile) {
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext.isNotEmpty() && ext in extensions && seen.add(child.uri.toString())) {
                        collected += PickedFile(
                            uri = child.uri,
                            name = name,
                            sizeBytes = child.length(),
                        )
                    }
                }
            }
        }

        walk(root, depth = 0)
        collected.sortedBy { it.name.lowercase() }
    }

    /** 列出已有产物（IO 线程）。 */
    suspend fun listOutputs(encode: Boolean): List<OutputItem> = withContext(Dispatchers.IO) {
        SilkStorage.ensureDirs()
        if (encode) SilkStorage.listEncoded() else SilkStorage.listDecoded()
    }

    /** 删除一个产物文件。 */
    suspend fun delete(item: OutputItem): Boolean = withContext(Dispatchers.IO) {
        val file = File(item.path)
        file.exists() && file.delete()
    }

    // ---------------------------------------------------------------- 解码

    /**
     * Silk → PCM（JNI）→ 封装音频 → 落盘到 `Silk解码器/解码`。
     *
     * 解码参数与旧实现完全一致（[SilkCoder.decode] 的默认 24000Hz / loss 0），
     * 唯一的区别是封装方式：
     * - [AudioOutputFormat.WAV]：写标准 44 字节头（采样率按真实的 24000Hz，
     *   旧实现硬编码 25000 会让播放速度偏快约 4%），内容 = PCM 原样；
     * - [AudioOutputFormat.MP3]：用 LAME（jump3r，纯 Java）按该采样率允许的
     *   最高码率压成真正的 MP3，而不是把 WAV 数据挂个 `.mp3` 后缀。
     *
     * @param reserved 本批次已经占用的输出文件名，用于避免同名输入互相覆盖
     */
    suspend fun decodeToAudio(
        picked: PickedFile,
        format: AudioOutputFormat = AudioOutputFormat.WAV,
        reserved: Set<String> = emptySet(),
        onStage: (DecodeStage, Float?) -> Unit,
    ): CodecResult = withContext(Dispatchers.IO) {
        SilkStorage.ensureDirs()

        val workDir = File(context.cacheDir, "silk_decode").apply { mkdirs() }
        val stamp = System.nanoTime()
        val inputFile = File(workDir, "input_$stamp.slk")
        val pcmFile = File(workDir, "output_$stamp.pcm")
        val outputFile = SilkStorage.pickOutputFile(
            dir = SilkStorage.decodeDir,
            baseName = picked.baseName,
            extension = format.extension,
            reserved = reserved,
        )
        // 先写同目录的临时文件，成功后再原子替换：中途失败不会留下截断的产物，
        // 也不会把上一次同名产物提前截断
        val tempOutput = File(outputFile.parentFile, "${outputFile.name}.$stamp.part")

        try {
            onStage(DecodeStage.Preparing, if (picked.sizeBytes > 0) 0f else null)
            copyUriToFile(picked.uri, inputFile, picked.sizeBytes) { fraction ->
                onStage(DecodeStage.Preparing, fraction)
            }

            coroutineContext.ensureActive()
            onStage(DecodeStage.Decoding, null)
            // ↓↓↓ 唯一的 native 入口，参数与旧实现保持一致
            SilkCoder.decode(inputFile.absolutePath, pcmFile.absolutePath)

            if (!pcmFile.exists() || pcmFile.length() == 0L) {
                return@withContext CodecResult.Failure("解码失败：请确认所选文件是有效的 Silk 文件")
            }

            coroutineContext.ensureActive()
            when (format) {
                AudioOutputFormat.WAV -> {
                    onStage(DecodeStage.Wrapping, 0f)
                    WavWriter.write(
                        pcmFile = pcmFile,
                        target = tempOutput,
                        sampleRate = DECODE_SAMPLE_RATE,
                        channels = DECODE_CHANNELS,
                    ) { fraction -> onStage(DecodeStage.Wrapping, fraction) }
                }

                AudioOutputFormat.MP3 -> {
                    onStage(DecodeStage.Encoding, 0f)
                    Mp3Encoder.encodePcmFile(
                        pcmFile = pcmFile,
                        target = tempOutput,
                        sampleRate = DECODE_SAMPLE_RATE,
                        channels = DECODE_CHANNELS,
                    ) { fraction -> onStage(DecodeStage.Encoding, fraction) }
                }
            }

            if (!tempOutput.exists() || tempOutput.length() == 0L) {
                return@withContext CodecResult.Failure("封装音频失败：输出文件为空")
            }

            Files.move(
                tempOutput.toPath(),
                outputFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            CodecResult.Success(
                OutputItem.fromFile(outputFile)
                    ?: return@withContext CodecResult.Failure("输出文件不可读"),
            )
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            CodecResult.Failure(t.message ?: t.javaClass.simpleName)
        } finally {
            inputFile.delete()
            pcmFile.delete()
            tempOutput.delete()
        }
    }

    // ---------------------------------------------------------------- 编码

    /**
     * 任意音频（MP3 / WAV / FLAC / AAC…）→ PCM（MediaCodec）→ Silk（JNI）。
     *
     * PCM 解析、声道下混、重采样的算法原样保留自旧 Activity，
     * 仅从 UI 层搬到了这里。
     *
     * 输出后缀由 [EncodeOptions.format] 决定：`.slk` 与 `.amr` 的**字节完全相同**，
     * 后者只是给只认 amr 后缀的播放器/工具用，编码参数没有任何差别。
     */
    suspend fun encodeToSilk(
        picked: PickedFile,
        options: EncodeOptions,
        reserved: Set<String> = emptySet(),
        onStage: (EncodeStage, Float?) -> Unit,
    ): CodecResult = withContext(Dispatchers.IO) {
        SilkStorage.ensureDirs()

        val workDir = File(context.cacheDir, "silk_encode").apply { mkdirs() }
        val stamp = System.nanoTime()
        val inputFile = File(workDir, "input_$stamp")
        val pcmFile = File(workDir, "pcm_$stamp.pcm")
        val outputFile = SilkStorage.pickOutputFile(
            dir = SilkStorage.encodeDir,
            baseName = picked.baseName,
            extension = options.extension,
            reserved = reserved,
        )
        // 同解码：先写临时文件，成功后替换，失败不留半成品
        val tempOutput = File(outputFile.parentFile, "${outputFile.name}.$stamp.part")

        try {
            onStage(EncodeStage.Reading, if (picked.sizeBytes > 0) 0f else null)
            copyUriToFile(picked.uri, inputFile, picked.sizeBytes) { fraction ->
                onStage(EncodeStage.Reading, fraction)
            }

            coroutineContext.ensureActive()
            onStage(EncodeStage.Decoding, null)
            val readyPcm = convertToPcm(inputFile, options.sampleRate, pcmFile)
                ?: return@withContext CodecResult.Failure("无法解析音频格式，请换一个音频文件试试")

            coroutineContext.ensureActive()
            onStage(EncodeStage.Encoding, null)
            SilkCoder.encode(
                readyPcm.absolutePath,
                tempOutput.absolutePath,
                options.tencent,
                options.sampleRate,
                24_000,
                (20 * options.sampleRate) / 1000,
                0,
                0,
                0,
                2,
                options.bitRate,
            )

            if (!tempOutput.exists() || tempOutput.length() == 0L) {
                return@withContext CodecResult.Failure("编码失败：输出文件为空")
            }

            Files.move(
                tempOutput.toPath(),
                outputFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            CodecResult.Success(
                OutputItem.fromFile(outputFile)
                    ?: return@withContext CodecResult.Failure("输出文件不可读"),
            )
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            CodecResult.Failure(t.message ?: t.javaClass.simpleName)
        } finally {
            inputFile.delete()
            pcmFile.delete()
            tempOutput.delete()
        }
    }

    // ---------------------------------------------------------------- 内部实现

    /** 把 content:// 的输入流拷贝到缓存文件，并按已拷贝比例回报进度。 */
    private suspend fun copyUriToFile(
        uri: Uri,
        destination: File,
        totalBytes: Long,
        onProgress: (Float) -> Unit,
    ) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法打开所选文件")
        input.use { source ->
            FileOutputStream(destination).use { sink ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var copied = 0L
                val step = maxOf(totalBytes / 50, 1L)
                var nextTick = step
                while (true) {
                    coroutineContext.ensureActive()
                    val read = source.read(buffer)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                    copied += read
                    if (totalBytes > 0 && copied >= nextTick) {
                        onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
                        nextTick += step
                    }
                }
                onProgress(1f)
            }
        }
    }

    /**
     * 使用 MediaExtractor + MediaCodec 将任意音频解码为 16bit 单声道 PCM，
     * 并把采样率对齐到目标值。失败时回退到"直接按 WAV 解析"。
     */
    private fun convertToPcm(inputFile: File, targetSampleRate: Int, pcmFile: File): File? {
        val tempDecodedFile = File(inputFile.parentFile, "${inputFile.name}_decoded.pcm")
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        return try {
            val ex = MediaExtractor()
            extractor = ex
            ex.setDataSource(inputFile.absolutePath)

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val format = ex.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            val format = audioFormat
            if (audioTrackIndex < 0 || format == null) return null

            ex.selectTrack(audioTrackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            val sourceSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val sourceChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val timeoutUs = 10_000L
            var inputDone = false
            var outputDone = false

            FileOutputStream(tempDecodedFile).use { sink ->
                while (!outputDone) {
                    if (!inputDone) {
                        val inputIndex = codec.dequeueInputBuffer(timeoutUs)
                        if (inputIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inputIndex)
                            if (inputBuffer == null) {
                                inputDone = true
                            } else {
                                val sampleSize = ex.readSampleData(inputBuffer, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(
                                        inputIndex, 0, 0, 0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                    )
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(
                                        inputIndex, 0, sampleSize, ex.sampleTime, 0,
                                    )
                                    ex.advance()
                                }
                            }
                        }
                    }

                    val outputIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    if (outputIndex >= 0) {
                        codec.getOutputBuffer(outputIndex)?.let { outputBuffer ->
                            if (bufferInfo.size > 0) {
                                val chunk = ByteArray(bufferInfo.size)
                                outputBuffer.position(bufferInfo.offset)
                                outputBuffer.get(chunk)
                                sink.write(chunk)
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val decoded = tempDecodedFile.readBytes()
            val processed = processAudioData(decoded, sourceSampleRate, sourceChannels, targetSampleRate)
            FileOutputStream(pcmFile).use { it.write(processed) }
            pcmFile
        } catch (t: Throwable) {
            // 回退：把输入直接当成 WAV 容器解析
            fallbackConvertWav(inputFile, targetSampleRate, pcmFile)
        } finally {
            // 无论成功、失败还是提前 return，都保证释放系统解码器
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor?.release() }
            tempDecodedFile.delete()
        }
    }

    /** 立体声下混为单声道 + 线性插值重采样，输出 16bit little-endian PCM。 */
    private fun processAudioData(
        data: ByteArray,
        sourceSampleRate: Int,
        sourceChannels: Int,
        targetSampleRate: Int,
    ): ByteArray {
        val shortBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = ShortArray(shortBuffer.remaining())
        shortBuffer.get(samples)

        val monoSamples = if (sourceChannels > 1) {
            val monoSize = samples.size / sourceChannels
            ShortArray(monoSize) { index ->
                var sum = 0
                for (channel in 0 until sourceChannels) {
                    sum += samples[index * sourceChannels + channel]
                }
                (sum / sourceChannels).toShort()
            }
        } else {
            samples
        }

        val resampled = if (sourceSampleRate != targetSampleRate) {
            resample(monoSamples, sourceSampleRate, targetSampleRate)
        } else {
            monoSamples
        }

        val result = ByteArray(resampled.size * 2)
        val resultBuffer = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in resampled) resultBuffer.putShort(sample)
        return result
    }

    private fun resample(input: ShortArray, inputRate: Int, outputRate: Int): ShortArray {
        if (inputRate == outputRate || input.isEmpty()) return input

        val ratio = inputRate.toDouble() / outputRate.toDouble()
        val outputLength = (input.size / ratio).toInt().coerceAtLeast(0)
        val output = ShortArray(outputLength)

        for (i in 0 until outputLength) {
            val srcIndex = i * ratio
            val index0 = srcIndex.toInt().coerceIn(0, input.size - 1)
            val index1 = (index0 + 1).coerceIn(0, input.size - 1)
            val fraction = srcIndex - index0
            val sample0 = input[index0].toInt()
            val sample1 = input[index1].toInt()
            output[i] = (sample0 + (sample1 - sample0) * fraction)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return output
    }

    /** 回退方案：把输入当作裸 WAV（RIFF/WAVE）解析出 PCM 数据。 */
    private fun fallbackConvertWav(inputFile: File, targetSampleRate: Int, outputFile: File): File? {
        return try {
            FileInputStream(inputFile).use { stream ->
                val header = ByteArray(44)
                if (stream.read(header) < 44) return null
                if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return null

                val headerBuffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val channels = headerBuffer.getShort(22).toInt()
                val sampleRate = headerBuffer.getInt(24)

                val pcmData = stream.readBytes()
                val processed = processAudioData(pcmData, sampleRate, channels, targetSampleRate)
                FileOutputStream(outputFile).use { it.write(processed) }
                outputFile
            }
        } catch (t: Throwable) {
            null
        }
    }

    companion object {
        /** native 解码固定输出 24000Hz / 单声道 / 16-bit（见 [SilkCoder.decode] 默认参数） */
        const val DECODE_SAMPLE_RATE = 24_000
        const val DECODE_CHANNELS = 1
    }
}
