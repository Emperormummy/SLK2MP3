package com.emperormummy.silk.ui.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.emperormummy.silk.MxApplication
import com.emperormummy.silk.core.PickedFile
import com.emperormummy.silk.core.SilkCodec
import com.emperormummy.silk.preview.AndroidAudioTrackFactory
import com.emperormummy.silk.preview.FilePcmSource
import com.emperormummy.silk.preview.Outcome
import com.emperormummy.silk.preview.PcmPlayerController
import com.emperormummy.silk.preview.PcmSidecar
import com.emperormummy.silk.preview.PlayerPlaybackStatus
import com.emperormummy.silk.preview.PreviewCache
import com.emperormummy.silk.preview.PreviewCacheKey
import com.emperormummy.silk.preview.PreviewDecoderSpec
import com.emperormummy.silk.preview.PreviewPcmRepository
import com.emperormummy.silk.preview.PreviewAudioFocus
import com.emperormummy.silk.preview.SilkJniVoiceDecoder
import com.emperormummy.silk.preview.SendResult
import com.emperormummy.silk.preview.VoiceFileItem
import com.emperormummy.silk.preview.VoiceFormatInspector
import com.emperormummy.silk.preview.VoiceHeaderInfo
import com.emperormummy.silk.preview.VoiceItemStatus
import com.emperormummy.silk.preview.VoiceMetrics
import com.emperormummy.silk.preview.VoiceWorkspace
import com.emperormummy.silk.preview.WaveBucket
import com.emperormummy.silk.preview.WaveformAnalyzer
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 需求 C 的状态机：Loading / Waveform / Playing / Paused / Error。 */
enum class PreviewPhase { Loading, Waveform, Playing, Paused, Error }

data class PreviewUiState(
    val selectedUri: String? = null,
    val selectedName: String = "",
    val selectedSizeBytes: Long = 0L,
    val selectedMtime: Long = 0L,
    val phase: PreviewPhase = PreviewPhase.Loading,
    val loadProgress: Float? = 0f,
    val loadStage: String = "准备中…",
    val errorMessage: String? = null,
    /** 缓存的基础包络（最多 4000 桶）；UI 按视图宽度 `remember` 重采样，不触发解码 */
    val baseBuckets: List<WaveBucket> = emptyList(),
    val positionMs: Long = 0L,
    val durationMs: Long? = null,
    val sourceInfo: VoiceHeaderInfo? = null,
    val decodable: Boolean = true,
    val unsupportedReason: String? = null,
    val pcmSampleFrames: Long? = null,
    val pcmSampleRate: Int? = null,
    val pcmChannels: Int? = null,
    val bitrateKbps: Double? = null,
    val bitrateIsEstimate: Boolean = true,
    val cacheStatusText: String = "未使用缓存",
    val selectionMode: Boolean = false,
    val checkedUris: Set<String> = emptySet(),
    val message: String? = null,
    val isErrorMessage: Boolean = false,
) {
    /** 长音频（>60s）标志：播放直接流式喂 AudioTrack，seek 走已缓存 PCM 精确跳帧。 */
    val isLongAudio: Boolean get() = (durationMs ?: 0L) > 60_000L
}

/**
 * 语音预览页 ViewModel。
 *
 * 文件列表与转码队列完全来自共享 [VoiceWorkspace]（`MxApplication` 单例），
 * 本 ViewModel 只持有当前选中文件的播放/波形/详情 UI 状态：
 * - 列表项**绝不解码 PCM**，只有 [previewSelection] 对应的文件才会触发解码与波形计算；
 * - 波形与播放共用 `PreviewCache` 里同一份缓存 PCM（避免重复解码）；
 * - `PcmPlayerController` 播放解码后的 PCM 直接写 AudioTrack，不转 WAV/MP3。
 */
class PreviewViewModel(application: Application) : AndroidViewModel(application) {

    val workspace: VoiceWorkspace =
        (application as? MxApplication)?.voiceWorkspace ?: VoiceWorkspace()

    /** 共享文件列表 / 选择 / 转码队列状态，UI 直接 collect 它观察。 */
    val workspaceState: StateFlow<com.emperormummy.silk.preview.WorkspaceState> = workspace.state

    private val appContext = application.applicationContext
    private val silkCodec = SilkCodec(appContext)
    private val previewCache = PreviewCache(appContext.cacheDir)
    private val pcmRepo = PreviewPcmRepository(previewCache, SilkJniVoiceDecoder())
    private val audioFocus = PreviewAudioFocus(appContext) { pausePlayback() }

    private val _ui = MutableStateFlow(PreviewUiState())
    val ui: StateFlow<PreviewUiState> = _ui.asStateFlow()

    /**
     * 高频播放位置（每 50ms 由播放器刷新一次），单独暴露而不放进 [ui]：
     * 波形 Canvas 在 draw 阶段读取它（只重绘不重组），时间文本只在小局部组合里订阅它，
     * 避免播放时整个预览页（列表/详情卡/底栏/玻璃模糊层）每秒 20 次全量重组。
     */
    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private var loadJob: Job? = null
    private val loadSeq = AtomicLong(0L)

    private var player: PcmPlayerController? = null
    private var playerCollectJob: Job? = null
    private var currentPcmFile: File? = null
    private var currentPcmSidecar: PcmSidecar? = null
    private var latestPositionFrame: Long = 0L

    /**
     * 由 PreviewScreen 的 `LaunchedEffect` 在进入组合及 `previewSelection` 变化时调用。
     *
     * - 不在 ViewModel `init` 里常驻收集 workspace：预览页不在屏幕上时（例如在转码页），
     *   绝不会被工作集的选中项/令牌变化唤醒去后台跑解码或复制文件；
     * - 若该 URI 的波形与 PCM 已经在内存中就绪（从转码页跳回、返回再进等场景），
     *   **直接原样 return，连 `_ui` 都不更新一次**，第 0 帧就展示原波形、原详情、原播放位置，零加载感。
     */
    fun syncWorkspaceSelection(uriString: String?) {
        if (uriString == null) {
            resetEmptySelection()
            return
        }
        val current = _ui.value
        val loadedPcm = currentPcmFile
        val alreadyReady = current.selectedUri == uriString &&
            loadedPcm != null && loadedPcm.isFile &&
            currentPcmSidecar != null &&
            current.phase != PreviewPhase.Loading &&
            current.phase != PreviewPhase.Error &&
            current.baseBuckets.isNotEmpty()
        if (!alreadyReady) {
            startLoad(uriString)
        }
    }

    // ---------------------------------------------------------------- 文件选择与加载

    /** 系统文件选择器返回后把文件加入共享工作集。遵守 200 个/批上限并给出提示。 */
    fun addUrisToPreview(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val distinct = uris.distinctBy { it.toString() }
            val infos = silkCodec.describeAll(distinct)
            val items = infos.map { picked ->
                VoiceFileItem(
                    uriString = picked.uri.toString(),
                    name = picked.name,
                    sizeBytes = picked.sizeBytes,
                    lastModified = 0L,
                    durationMs = null,
                    status = VoiceItemStatus.PendingPreview,
                    decodable = true,
                    formatLabel = null,
                )
            }
            val res = workspace.addPreviewFiles(items)
            when {
                res.overflow > 0 -> setMessage("单次最多添加 ${VoiceWorkspace.DEFAULT_MAX_BATCH_FILES} 个文件，超出的 ${res.overflow} 个请分批添加", isError = true)
                res.added == 0 && res.duplicates > 0 -> setMessage("所选文件已在预览列表中", isError = false)
                else -> clearMessage()
            }
        }
    }

    /** 点击顶部列表行切换当前预览目标。 */
    fun selectFile(uriString: String) {
        if (uriString == workspace.snapshot().previewSelection) return
        workspace.selectPreview(uriString)
    }

    /** 错误重试 / 手动刷新。 */
    fun retry() {
        val uri = _ui.value.selectedUri ?: return
        startLoad(uri)
    }

    private fun startLoad(uriString: String) {
        val seq = loadSeq.incrementAndGet()
        loadJob?.cancel()
        releasePlayer()
        latestPositionFrame = 0L
        _positionMs.value = 0L
        currentPcmFile = null
        currentPcmSidecar = null

        val item = workspace.snapshot().items.firstOrNull { it.uriString == uriString }
        _ui.value = PreviewUiState(
            selectedUri = uriString,
            selectedName = item?.name ?: uriString.substringAfterLast('/'),
            selectedSizeBytes = item?.sizeBytes ?: 0L,
            selectedMtime = item?.lastModified ?: 0L,
            phase = PreviewPhase.Loading,
            loadProgress = 0f,
            loadStage = "正在读取文件信息…",
        )

        loadJob = viewModelScope.launch {
            val workDir = File(appContext.cacheDir, "preview_tmp").apply { mkdirs() }
            var localInput: File? = null
            try {
                val uri = Uri.parse(uriString)
                // 复用现有 SilkCodec.describe 获取显示名与大小；mtime 单独查询 SAF 列（提供方不保证总有）
                val metaPair = withContext(Dispatchers.IO) {
                    val picked: PickedFile = silkCodec.describe(uri)
                    val mtime = queryLastModified(uri) ?: (item?.lastModified ?: 0L)
                    Pair(picked, mtime)
                }
                val picked = metaPair.first
                val mtime = metaPair.second
                val name = picked.name.ifBlank { item?.name ?: "未命名语音" }
                if (isStaleLoad(seq)) return@launch

                // 1) 极速路径：先用 (uri, size, mtime, 解码器参数) 算 key 直查磁盘缓存。
                //    命中即跳过「源文件复制到临时目录 + 全文件帧扫描 + JNI 解码」，只读几个 KB 级 sidecar/波形文件。
                if (picked.sizeBytes > 0L) {
                    val quickKey = PreviewCacheKey.compute(
                        uriString = uriString,
                        sizeBytes = picked.sizeBytes,
                        lastModified = mtime,
                        decoderVersion = PreviewDecoderSpec.DECODER_VERSION,
                        sampleRate = PreviewDecoderSpec.DECODE_SAMPLE_RATE,
                        channels = PreviewDecoderSpec.DECODE_CHANNELS,
                    )
                    val quickPcm = pcmRepo.peekCachedPcm(quickKey)
                    if (quickPcm != null) {
                        if (isStaleLoad(seq)) return@launch
                        applyPcmResult(
                            uriString = uriString,
                            key = quickKey,
                            pcm = quickPcm,
                            actualSizeBytes = picked.sizeBytes,
                            seq = seq,
                        )
                        return@launch
                    }
                }

                // 2) 完整路径：复制到本地临时文件 → 前置校验/扫帧 → 查缓存或 JNI 解码入库
                _ui.update { it.copy(selectedName = name, selectedMtime = mtime, loadStage = "正在读取文件到临时缓冲区…") }
                val tempFile = File(workDir, "in_${System.nanoTime()}.bin")
                localInput = tempFile
                var lastCopyStep = -1
                copyUriToLocal(uri, tempFile, picked.sizeBytes) { fraction ->
                    val step = ((fraction * 0.15f) * 100f).toInt()
                    if (step != lastCopyStep || fraction >= 1f) {
                        lastCopyStep = step
                        _ui.update { st ->
                            if (st.phase == PreviewPhase.Loading) {
                                st.copy(loadProgress = (fraction * 0.15f).coerceIn(0f, 0.15f))
                            } else st
                        }
                    }
                }

                val actualSize = tempFile.length()
                val key = PreviewCacheKey.compute(
                    uriString = uriString,
                    sizeBytes = actualSize,
                    lastModified = mtime,
                    decoderVersion = PreviewDecoderSpec.DECODER_VERSION,
                    sampleRate = PreviewDecoderSpec.DECODE_SAMPLE_RATE,
                    channels = PreviewDecoderSpec.DECODE_CHANNELS,
                )

                if (isStaleLoad(seq)) return@launch

                val pcmResult = pcmRepo.obtainPcm(
                    key = key,
                    localInputFile = tempFile,
                    sourceSizeBytes = actualSize,
                    sourceMtime = mtime,
                    onStage = { progress, label ->
                        _ui.update { st ->
                            if (st.phase == PreviewPhase.Loading) {
                                st.copy(loadProgress = progress ?: st.loadProgress, loadStage = label)
                            } else st
                        }
                    },
                )

                if (isStaleLoad(seq)) return@launch

                when (pcmResult) {
                    is Outcome.Failure -> applyPcmFailure(uriString, pcmResult.error)
                    is Outcome.Success -> applyPcmResult(uriString, key, pcmResult.value, actualSize, seq)
                }
            } catch (ce: CancellationException) {
                // 用户切换了选中项或页面销毁：安静退出，不写 Error 状态
                throw ce
            } catch (t: Throwable) {
                if (!isStaleLoad(seq)) {
                    _ui.update { st ->
                        st.copy(phase = PreviewPhase.Error, errorMessage = "预览失败：${t.message ?: t.javaClass.simpleName}")
                    }
                }
            } finally {
                localInput?.delete()
            }
        }
    }

    private suspend fun applyPcmFailure(uriString: String, err: com.emperormummy.silk.preview.VoicePreviewError) {
        val header = (err as? com.emperormummy.silk.preview.VoicePreviewError.UnsupportedAmr)?.headerInfo
        val unsupported = err is com.emperormummy.silk.preview.VoicePreviewError.UnsupportedAmr
        val durationMs = header?.frameBasedDurationMs
        val markUndecodable = unsupported ||
            err is com.emperormummy.silk.preview.VoicePreviewError.EmptyFile ||
            err is com.emperormummy.silk.preview.VoicePreviewError.TooShort ||
            err is com.emperormummy.silk.preview.VoicePreviewError.UnknownMagic ||
            err is com.emperormummy.silk.preview.VoicePreviewError.NoFrames ||
            err is com.emperormummy.silk.preview.VoicePreviewError.CorruptPacketLength
        _ui.update { st ->
            st.copy(
                phase = PreviewPhase.Error,
                errorMessage = err.detailText,
                decodable = !markUndecodable,
                unsupportedReason = if (unsupported) err.detailText else null,
                sourceInfo = header,
                durationMs = durationMs ?: st.durationMs,
                bitrateKbps = header?.amrPayloadBitrateKbps,
                bitrateIsEstimate = header?.amrPayloadBitrateKbps == null,
                pcmSampleFrames = null,
                pcmSampleRate = null,
                pcmChannels = null,
            )
        }
        // 同步工作集徽标：不可解码 / 损坏无法识别的文件打上“不可解码”，阻止误送去转码
        workspace.updateFileMetadata(
            uriString = uriString,
            durationMs = durationMs,
            formatLabel = header?.formatLabel,
            decodable = !markUndecodable,
            unsupportedReason = if (markUndecodable) err.detailText else null,
        )
    }

    private suspend fun applyPcmResult(
        uriString: String,
        key: String,
        pcm: PreviewPcmRepository.CachedPcm,
        actualSizeBytes: Long,
        seq: Long,
    ) {
        val sidecar = pcm.sidecar
        val header = pcm.headerInfo
        val durationMs = VoiceMetrics.pcmDurationMs(sidecar.sampleFrames, sidecar.sampleRate)
        val bitrate = VoiceMetrics.estimatedSilkBitrateKbps(actualSizeBytes, durationMs)
        withContext(Dispatchers.IO) { previewCache.saveHeaderInfo(key, header) }

        // 波形优先复用波形缓存；未命中则从缓存 PCM 流式分块计算基础包络（不整段进内存）
        val waveCachedBefore = withContext(Dispatchers.IO) { previewCache.readWaveform(key) }
        val baseBuckets = if (waveCachedBefore != null) {
            _ui.update { it.copy(loadProgress = 0.95f, loadStage = "已命中缓存，正在准备播放器…") }
            waveCachedBefore
        } else {
            var lastWavePct5 = -1
            val computed = withContext(Dispatchers.IO) {
                WaveformAnalyzer.fromPcmFile(
                    pcmFile = pcm.pcmFile,
                    sampleRate = sidecar.sampleRate,
                    channels = sidecar.channels,
                    bitsPerSample = sidecar.bitsPerSample,
                    bucketCount = WaveformAnalyzer.BASE_BUCKETS,
                    onProgress = { f ->
                        val pct5 = (f * 20f).toInt() // 每 5% 只发一次，避免同一档内反复发 Flow
                        if (pct5 != lastWavePct5 || f >= 1f) {
                            lastWavePct5 = pct5
                            _ui.update { st ->
                                if (st.phase == PreviewPhase.Loading) st.copy(loadProgress = 0.55f + f * 0.4f) else st
                            }
                        }
                    },
                    isCancelled = { isStaleLoad(seq) },
                )
            }
            if (isStaleLoad(seq)) return
            withContext(Dispatchers.IO) {
                previewCache.saveWaveform(key, sidecar.sampleRate, sidecar.sampleFrames, computed)
            }
            computed
        }

        withContext(Dispatchers.IO) { previewCache.pruneLru(protectedKeys = setOf(key)) }
        workspace.updateFileMetadata(
            uriString = uriString,
            durationMs = durationMs,
            formatLabel = header.formatLabel,
            decodable = true,
            unsupportedReason = null,
        )

        if (isStaleLoad(seq)) return
        currentPcmFile = pcm.pcmFile
        currentPcmSidecar = sidecar
        latestPositionFrame = 0L
        _positionMs.value = 0L
        attachPlayer(pcm.pcmFile, sidecar)
        _ui.update { st ->
            st.copy(
                selectedName = st.selectedName.ifBlank { pcm.pcmFile.name },
                phase = PreviewPhase.Waveform,
                baseBuckets = baseBuckets,
                loadProgress = 1f,
                loadStage = "就绪",
                positionMs = 0L,
                durationMs = durationMs,
                sourceInfo = header,
                decodable = true,
                unsupportedReason = null,
                pcmSampleFrames = sidecar.sampleFrames,
                pcmSampleRate = sidecar.sampleRate,
                pcmChannels = sidecar.channels,
                bitrateKbps = bitrate,
                bitrateIsEstimate = true,
                cacheStatusText = buildString {
                    append(if (pcm.fromCache) "PCM 缓存命中" else "本次解码并新建 PCM 缓存")
                    append(" · 波形缓存")
                    append(if (waveCachedBefore != null) "命中" else "已生成")
                },
            )
        }
    }

    private fun isStaleLoad(seq: Long): Boolean = seq != loadSeq.get()

    private suspend fun copyUriToLocal(uri: Uri, target: File, totalBytes: Long, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法打开所选文件（可能已被移动或权限被收回）")
            input.use { source ->
                target.outputStream().buffered(64 * 1024).use { sink ->
                    val buffer = ByteArray(32 * 1024)
                    var copied = 0L
                    var lastSent = -1f
                    while (true) {
                        coroutineContext.ensureActive()
                        val r = source.read(buffer)
                        if (r <= 0) break
                        sink.write(buffer, 0, r)
                        copied += r
                        if (totalBytes > 0L) {
                            val f = (copied.toFloat() / totalBytes).coerceIn(0f, 1f)
                            if (f - lastSent >= 0.04f || f >= 1f) {
                                onProgress(f)
                                lastSent = f
                            }
                        }
                    }
                }
            }
            Unit
        }

    private fun queryLastModified(uri: Uri): Long? = runCatching {
        appContext.contentResolver.query(uri, arrayOf("last_modified"), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex("last_modified")
                if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else null
            } else null
        }
    }.getOrNull()

    // ---------------------------------------------------------------- 播放器生命周期

    private fun attachPlayer(pcmFile: File, sidecar: PcmSidecar, initialFrame: Long = 0L) {
        releasePlayer()
        val controller = PcmPlayerController(
            scope = viewModelScope,
            trackFactory = AndroidAudioTrackFactory(),
            pcmSource = FilePcmSource(pcmFile, sidecar.sampleFrames),
            sampleRate = sidecar.sampleRate,
            channels = sidecar.channels,
            initialPositionFrame = initialFrame,
        )
        player = controller
        playerCollectJob = viewModelScope.launch {
            // drop(1)：跳过控制器初值，避免 attach 时的初始状态覆盖刚设置好的界面位置/状态
            controller.snapshot.drop(1).collect { snap ->
                latestPositionFrame = snap.positionFrame
                val posMs = VoiceMetrics.pcmDurationMs(snap.positionFrame, sidecar.sampleRate)
                if (_positionMs.value != posMs) _positionMs.value = posMs
                val mapped = when (snap.status) {
                    PlayerPlaybackStatus.Playing -> PreviewPhase.Playing
                    PlayerPlaybackStatus.Paused -> PreviewPhase.Paused
                    PlayerPlaybackStatus.Waveform -> PreviewPhase.Waveform
                }
                _ui.update { st ->
                    when {
                        st.phase == PreviewPhase.Loading || st.phase == PreviewPhase.Error -> st
                        // 播放中位置跳动只更新 _positionMs，不触发 _ui 发射（页面不重组）
                        mapped == PreviewPhase.Playing && st.phase == PreviewPhase.Playing -> st
                        st.phase == mapped && st.positionMs == posMs -> st
                        else -> st.copy(phase = mapped, positionMs = posMs)
                    }
                }
            }
        }
    }

    /** 后台切回或离开页面后又点播放时，复用已缓存的 PCM 文件重建播放器（不重新解码）。 */
    private fun ensurePlayerAttached(): PcmPlayerController? {
        player?.let { return it }
        val pcmFile = currentPcmFile?.takeIf { it.isFile } ?: return null
        val sidecar = currentPcmSidecar ?: return null
        val resume = latestPositionFrame
        attachPlayer(pcmFile, sidecar, initialFrame = resume)
        if (resume > 0L) {
            player?.seekToFrame(resume)
        }
        return player
    }

    private fun releasePlayer() {
        playerCollectJob?.cancel()
        playerCollectJob = null
        player?.release()
        player = null
    }

    // ---------------------------------------------------------------- 播放控制与生命周期回调

    fun togglePlayPause() {
        if (_ui.value.phase == PreviewPhase.Playing) {
            pausePlayback()
        } else {
            val p = ensurePlayerAttached() ?: run {
                setMessage("音频尚未准备好，请稍候或点重试", isError = true)
                return
            }
            if (audioFocus.request()) {
                p.play()
            } else {
                setMessage("暂时无法获取音频焦点（可能正被其他应用占用）", isError = true)
            }
        }
    }

    fun pausePlayback() {
        player?.pause()
        audioFocus.abandon()
        if (_ui.value.phase == PreviewPhase.Playing) {
            _ui.update { it.copy(phase = PreviewPhase.Paused) }
        }
    }

    /** 波形点击/拖动或进度调整：fraction ∈ [0, 1]。 */
    fun seekToFraction(fraction: Float) {
        val sidecar = currentPcmSidecar ?: return
        val targetFrame = (fraction.coerceIn(0f, 1f) * sidecar.sampleFrames).toLong()
        latestPositionFrame = targetFrame
        val posMs = VoiceMetrics.pcmDurationMs(targetFrame, sidecar.sampleRate)
        _positionMs.value = posMs
        _ui.update { it.copy(positionMs = posMs) }
        val p = ensurePlayerAttached()
        if (p != null) {
            p.seekToFrame(targetFrame)
        }
    }

    fun seekBy(deltaMs: Long) {
        val duration = _ui.value.durationMs ?: return
        // 以实时 _positionMs 为准（播放中 _ui.positionMs 不随每帧跳动）
        val nextMs = (_positionMs.value + deltaMs).coerceIn(0L, duration)
        if (duration > 0L) seekToFraction(nextMs.toFloat() / duration.toFloat())
    }

    /** 加载中点击「取消」：终止当前预览解码协程并回到就绪空态（不抛错）。 */
    fun cancelLoading() {
        if (_ui.value.phase != PreviewPhase.Loading) return
        loadSeq.incrementAndGet()
        loadJob?.cancel()
        loadJob = null
        releasePlayer()
        _positionMs.value = 0L
        _ui.update {
            it.copy(phase = PreviewPhase.Waveform, loadProgress = 0f, loadStage = "已取消解析，可点重试重新加载")
        }
    }

    /** Compose `LifecycleEventEffect(ON_PAUSE)` 回调：立即暂停声音。 */
    fun onLifecyclePause() {
        pausePlayback()
    }

    /** Compose `LifecycleEventEffect(ON_STOP)` 回调：切后台时彻底释放 AudioTrack，位置保留。 */
    fun onLifecycleStop() {
        val keepFrame = latestPositionFrame
        releasePlayer()
        latestPositionFrame = keepFrame
        audioFocus.abandon()
        val keepMs = currentPcmSidecar?.let { VoiceMetrics.pcmDurationMs(keepFrame, it.sampleRate) } ?: _ui.value.positionMs
        _positionMs.value = keepMs
        _ui.update { st ->
            if (st.phase == PreviewPhase.Playing || st.phase == PreviewPhase.Paused) {
                st.copy(phase = PreviewPhase.Paused, positionMs = keepMs)
            } else st
        }
    }

    /** Compose `DisposableEffect.onDispose` 回调：离开预览页时释放播放器与焦点（文件列表保留在 Workspace）。 */
    fun onScreenDisposed() {
        onLifecycleStop()
    }

    private fun resetEmptySelection() {
        loadSeq.incrementAndGet()
        loadJob?.cancel()
        releasePlayer()
        currentPcmFile = null
        currentPcmSidecar = null
        _positionMs.value = 0L
        _ui.value = PreviewUiState(phase = PreviewPhase.Waveform)
    }

    // ---------------------------------------------------------------- 多选与「发送到解码」

    fun toggleSelectionMode() {
        val next = !_ui.value.selectionMode
        _ui.update { it.copy(selectionMode = next, checkedUris = if (next) it.checkedUris else emptySet()) }
    }

    fun toggleChecked(uriString: String) {
        _ui.update { st ->
            val next = st.checkedUris.toMutableSet()
            if (!next.add(uriString)) next.remove(uriString)
            st.copy(selectionMode = true, checkedUris = next)
        }
    }

    fun toggleSelectAll() {
        val allSendable = workspace.snapshot().items.filter { it.decodable }.map { it.uriString }.toSet()
        _ui.update { st ->
            val allChecked = allSendable.isNotEmpty() && allSendable.all { it in st.checkedUris }
            st.copy(
                selectionMode = true,
                checkedUris = if (allChecked) emptySet() else allSendable,
            )
        }
    }

    /**
     * 发送到解码（幂等入队，不自动开始转码）：
     * 非多选模式发送当前选中文件；多选模式发送勾选集合。入队后退出多选模式。
     */
    fun sendToTranscode(): SendResult {
        val state = _ui.value
        val uris = if (state.selectionMode) state.checkedUris.toList() else listOfNotNull(state.selectedUri)
        val res = workspace.sendToTranscode(uris)
        if (res.added > 0 && state.selectionMode) {
            _ui.update { it.copy(selectionMode = false, checkedUris = emptySet()) }
        }
        return res
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    private fun setMessage(text: String, isError: Boolean) =
        _ui.update { it.copy(message = text, isErrorMessage = isError) }

    override fun onCleared() {
        releasePlayer()
        audioFocus.abandon()
        loadJob?.cancel()
        super.onCleared()
    }
}
