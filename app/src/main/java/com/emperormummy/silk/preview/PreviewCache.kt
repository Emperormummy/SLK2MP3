package com.emperormummy.silk.preview

import com.emperormummy.silk.core.SilkCodec

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.Properties

/** 预览解码器版本标识：进入缓存键，解码器参数或封装口径升级时递增可避免误读旧缓存。 */
object PreviewDecoderSpec {
    const val DECODER_NAME = "SilkCoder JNI（SKP SILK v3 SDK）"
    const val DECODER_VERSION = "silk-v3-jni-api24k-v1"
    const val DECODE_SAMPLE_RATE = SilkCodec.DECODE_SAMPLE_RATE
    const val DECODE_CHANNELS = SilkCodec.DECODE_CHANNELS
    const val PCM_BITS_PER_SAMPLE = 16
}

/** 缓存键的纯函数计算。 */
object PreviewCacheKey {
    /**
     * 输入维度：URI + size + mtime + 解码器版本 + 采样率 + 声道数。
     * 输出 64 位十六进制 SHA-256 字符串，复杂度 O(输入字符串长度)。
     */
    fun compute(
        uriString: String,
        sizeBytes: Long,
        lastModified: Long,
        decoderVersion: String,
        sampleRate: Int,
        channels: Int,
    ): String {
        val raw = "$uriString|$sizeBytes|$lastModified|$decoderVersion|$sampleRate|$channels"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xFF) }
    }
}

/** PCM 缓存的 sidecar 元数据（防止把不同采样率/声道/位深的 PCM 混播）。 */
data class PcmSidecar(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val sampleFrames: Long,
    val pcmBytes: Long,
    val sourceSizeBytes: Long,
    val sourceMtime: Long,
    val decoderVersion: String,
)

/**
 * 预览专用缓存（与转换管线目录完全隔离）：
 * - PCM 放在 `<cacheRoot>/preview_pcm/<key>.pcm` + sidecar `<key>.properties`；
 * - 波形基础包络放在 `<cacheRoot>/waveform/<key>.swk`；
 * - 读写均走临时文件 + 原子改名，避免半截缓存被当成有效数据；
 * - 超过字节配额时按 `lastModified` 做 LRU 淘汰，并跳过 [pruneLru] 指定的正在使用 key。
 *
 * 纯 JVM 实现（只依赖 `java.io` / `java.nio`），可在单元测试里用临时目录直接测试。
 */
class PreviewCache(
    private val cacheRoot: File,
    private val maxPcmBytes: Long = DEFAULT_MAX_PCM_BYTES,
    private val maxWaveBytes: Long = DEFAULT_MAX_WAVE_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val pcmDir = File(cacheRoot, "preview_pcm")
    private val waveDir = File(cacheRoot, "waveform")

    fun pcmFile(key: String): File = File(pcmDir, "$key.pcm")
    fun pcmMetaFile(key: String): File = File(pcmDir, "$key.properties")
    fun waveformFile(key: String): File = File(waveDir, "$key.swk")
    /** 给新建解码输出用的临时文件（放在 preview_pcm 目录内保证同分区原子移动）。 */
    fun newTempPcmFile(): File {
        pcmDir.mkdirs()
        return File(pcmDir, "decode_${System.nanoTime()}.pcm.part")
    }

    /**
     * 读取并校验 sidecar + PCM 文件：采样率/位深/声道必须在合法范围，且 PCM 字节数严格等于
     * `sampleFrames * channels * (bitsPerSample/8)`；任一不符立即清除这对缓存并返回 null。
     */
    fun readPcmSidecar(key: String): PcmSidecar? {
        val pcm = pcmFile(key)
        val metaFile = pcmMetaFile(key)
        if (!pcm.isFile || !metaFile.isFile) {
            pcm.delete()
            metaFile.delete()
            return null
        }
        val sidecar = runCatching {
            val props = Properties()
            metaFile.inputStream().use { props.load(it) }
            PcmSidecar(
                sampleRate = props.getProperty("sampleRate")!!.toInt(),
                channels = props.getProperty("channels")!!.toInt(),
                bitsPerSample = props.getProperty("bitsPerSample")!!.toInt(),
                sampleFrames = props.getProperty("sampleFrames")!!.toLong(),
                pcmBytes = props.getProperty("pcmBytes")!!.toLong(),
                sourceSizeBytes = props.getProperty("sourceSizeBytes")!!.toLong(),
                sourceMtime = props.getProperty("sourceMtime")!!.toLong(),
                decoderVersion = props.getProperty("decoderVersion")!!,
            )
        }.getOrNull()

        val valid = sidecar != null &&
            sidecar.sampleRate > 0 &&
            sidecar.channels >= 1 &&
            sidecar.bitsPerSample == 16 &&
            sidecar.sampleFrames > 0L &&
            sidecar.decoderVersion.isNotBlank() &&
            sidecar.pcmBytes == pcm.length() &&
            sidecar.pcmBytes == sidecar.sampleFrames * sidecar.channels * (sidecar.bitsPerSample / 8)
        if (!valid) {
            invalidatePcm(key)
            return null
        }
        // LRU 命中刷新时间戳
        pcm.setLastModified(clock())
        return sidecar
    }

    /** 把解码完成的临时 PCM 原子入库，并写入 sidecar。 */
    fun commitPcm(key: String, tempPcmFile: File, sidecar: PcmSidecar): File {
        pcmDir.mkdirs()
        val target = pcmFile(key)
        atomicMove(tempPcmFile, target)
        val props = Properties().apply {
            setProperty("sampleRate", sidecar.sampleRate.toString())
            setProperty("channels", sidecar.channels.toString())
            setProperty("bitsPerSample", sidecar.bitsPerSample.toString())
            setProperty("sampleFrames", sidecar.sampleFrames.toString())
            setProperty("pcmBytes", sidecar.pcmBytes.toString())
            setProperty("sourceSizeBytes", sidecar.sourceSizeBytes.toString())
            setProperty("sourceMtime", sidecar.sourceMtime.toLong().toString())
            setProperty("decoderVersion", sidecar.decoderVersion)
        }
        val metaTmp = File(pcmDir, "$key.properties.tmp")
        metaTmp.outputStream().use { props.store(it, "SLK2MP3 preview PCM sidecar") }
        atomicMove(metaTmp, pcmMetaFile(key))
        val now = clock()
        target.setLastModified(now)
        pcmMetaFile(key).setLastModified(now)
        return target
    }

    fun invalidatePcm(key: String) {
        pcmFile(key).delete()
        pcmMetaFile(key).delete()
        headerMetaFile(key).delete()
    }

    /**
     * 源文件头/帧结构元信息缓存（`<key>.hdr`）：命中 PCM 磁盘缓存时可直接恢复详情面板的
     * 「格式/魔数/版本/包数」字段，无需重新复制源文件或重扫全文件帧。
     * 复杂度：O(字段长度)，固定十几个属性项，微秒级读写。
     */
    fun saveHeaderInfo(key: String, info: VoiceHeaderInfo) {
        pcmDir.mkdirs()
        val props = Properties().apply {
            setProperty("kind", info.kind.name)
            setProperty("formatLabel", info.formatLabel)
            setProperty("magicHex", info.magicHex)
            setProperty("magicAscii", info.magicAscii)
            setProperty("versionLabel", info.versionLabel)
            setProperty("headerBytes", info.headerBytes.toString())
            setProperty("isTencentPrefix", info.isTencentPrefix.toString())
            info.sourceSampleRateHz?.let { setProperty("sourceSampleRateHz", it.toString()) }
            info.channels?.let { setProperty("channels", it.toString()) }
            setProperty("frameOrPacketCount", info.frameOrPacketCount.toString())
            setProperty("truncatedTail", info.truncatedTail.toString())
            info.amrPayloadBitrateKbps?.let { setProperty("amrPayloadBitrateKbps", it.toString()) }
            info.frameBasedDurationMs?.let { setProperty("frameBasedDurationMs", it.toString()) }
        }
        val tmp = File(pcmDir, "$key.hdr.tmp")
        runCatching {
            tmp.outputStream().use { props.store(it, "SLK2MP3 preview header info") }
            atomicMove(tmp, headerMetaFile(key))
            headerMetaFile(key).setLastModified(clock())
        }
        tmp.delete()
    }

    fun readHeaderInfo(key: String): VoiceHeaderInfo? {
        val file = headerMetaFile(key)
        if (!file.isFile) return null
        return runCatching {
            val props = Properties()
            file.inputStream().use { props.load(it) }
            val kind = VoiceCodecKind.valueOf(props.getProperty("kind")!!)
            VoiceHeaderInfo(
                kind = kind,
                formatLabel = props.getProperty("formatLabel")!!,
                magicHex = props.getProperty("magicHex")!!,
                magicAscii = props.getProperty("magicAscii")!!,
                versionLabel = props.getProperty("versionLabel")!!,
                headerBytes = props.getProperty("headerBytes")!!.toInt(),
                isTencentPrefix = props.getProperty("isTencentPrefix")!!.toBooleanStrict(),
                sourceSampleRateHz = props.getProperty("sourceSampleRateHz")?.toIntOrNull(),
                channels = props.getProperty("channels")?.toIntOrNull(),
                frameOrPacketCount = props.getProperty("frameOrPacketCount")!!.toLong(),
                truncatedTail = props.getProperty("truncatedTail")?.toBooleanStrictOrNull() ?: false,
                amrPayloadBitrateKbps = props.getProperty("amrPayloadBitrateKbps")?.toDoubleOrNull(),
                frameBasedDurationMs = props.getProperty("frameBasedDurationMs")?.toLongOrNull(),
            )
        }.getOrNull()
    }

    private fun headerMetaFile(key: String): File = File(pcmDir, "$key.hdr")

    /** 读取波形基础包络缓存（含魔数/版本/长度校验）。 */
    fun readWaveform(key: String): List<WaveBucket>? {
        val file = waveformFile(key)
        if (!file.isFile) return null
        return runCatching {
            DataInputStream(file.inputStream().buffered()).use { dis ->
                val magic = dis.readInt()
                val version = dis.readInt()
                val sampleRate = dis.readInt()
                dis.readLong() // totalFrames（元信息保留）
                val count = dis.readInt()
                if (magic != WAVE_MAGIC || version != WAVE_FORMAT_VERSION ||
                    sampleRate <= 0 || count !in 1..WaveformAnalyzer.MAX_VIEW_BUCKETS
                ) {
                    return null
                }
                // 严格校验文件长度 = 24 字节头 + count * 16 字节（min, max, peak, rms 四个 float）
                if (file.length() != 24L + count * 16L) return null
                List(count) {
                    WaveBucket(
                        min = dis.readFloat(),
                        max = dis.readFloat(),
                        peak = dis.readFloat(),
                        rms = dis.readFloat(),
                    )
                }
            }
        }.getOrNull()
    }

    fun saveWaveform(key: String, sampleRate: Int, totalFrames: Long, buckets: List<WaveBucket>) {
        if (buckets.isEmpty() || buckets.size > WaveformAnalyzer.MAX_VIEW_BUCKETS) return
        waveDir.mkdirs()
        val tmp = File(waveDir, "$key.swk.tmp")
        runCatching {
            DataOutputStream(tmp.outputStream().buffered()).use { dos ->
                dos.writeInt(WAVE_MAGIC)
                dos.writeInt(WAVE_FORMAT_VERSION)
                dos.writeInt(sampleRate)
                dos.writeLong(totalFrames)
                dos.writeInt(buckets.size)
                buckets.forEach { b ->
                    dos.writeFloat(b.min)
                    dos.writeFloat(b.max)
                    dos.writeFloat(b.peak)
                    dos.writeFloat(b.rms)
                }
            }
            atomicMove(tmp, waveformFile(key))
            waveformFile(key).setLastModified(clock())
        }
        tmp.delete()
    }

    /** 调试面板用：当前 key 的缓存命中状态与占用大小。 */
    fun cacheStatus(key: String): Pair<Boolean, Boolean> =
        Pair(pcmMetaFile(key).isFile && pcmFile(key).isFile, waveformFile(key).isFile)

    fun totalCacheBytes(): Long {
        val pcm = pcmDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        val wave = waveDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        return pcm + wave
    }

    /**
     * 按 LRU 淘汰超出配额的旧文件；[protectedKeys]（当前选中/正在解码或播放的 key）永不淘汰。
     * 复杂度 O(N log N)（N 为缓存文件数，通常几十到几百个）。
     */
    fun pruneLru(protectedKeys: Set<String> = emptySet()) {
        pruneDirectory(
            dir = pcmDir,
            suffix = ".pcm",
            maxBytes = maxPcmBytes,
            protectedKeys = protectedKeys,
            onEvict = { file -> invalidatePcm(file.nameWithoutExtension) },
        )
        pruneDirectory(
            dir = waveDir,
            suffix = ".swk",
            maxBytes = maxWaveBytes,
            protectedKeys = protectedKeys,
            onEvict = { file -> file.delete() },
        )
        // 顺手清理残留的 .tmp / .part 临时文件，以及对应 PCM 已被淘汰的孤儿 .hdr 头信息文件
        pcmDir.listFiles()?.forEach { f ->
            when {
                f.name.endsWith(".tmp") || f.name.endsWith(".part") -> f.delete()
                f.name.endsWith(".hdr") -> {
                    val key = f.name.removeSuffix(".hdr")
                    if (!pcmFile(key).isFile) f.delete()
                }
            }
        }
        waveDir.listFiles()?.forEach { if (it.name.endsWith(".tmp")) it.delete() }
    }

    private fun pruneDirectory(
        dir: File,
        suffix: String,
        maxBytes: Long,
        protectedKeys: Set<String>,
        onEvict: (File) -> Unit,
    ) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(suffix) }?.toMutableList() ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortBy { it.lastModified() }
        for (file in files) {
            if (total <= maxBytes) break
            val key = file.name.removeSuffix(suffix)
            if (key in protectedKeys) continue
            val len = file.length()
            onEvict(file)
            total -= len
        }
    }

    private fun atomicMove(source: File, target: File) {
        target.parentFile?.mkdirs()
        runCatching {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.getOrElse {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val DEFAULT_MAX_PCM_BYTES = 128L * 1024L * 1024L // 128 MB（约可存 45 分钟 24kHz 单声道 PCM）
        const val DEFAULT_MAX_WAVE_BYTES = 16L * 1024L * 1024L
        private const val WAVE_MAGIC = 0x53574B31 // "SWK1"
        private const val WAVE_FORMAT_VERSION = 1
    }
}
