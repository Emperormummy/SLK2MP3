package com.emperormummy.silk.ui.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.emperormummy.silk.MxApplication
import com.emperormummy.silk.core.AudioOutputFormat
import com.emperormummy.silk.core.BatchStatus
import com.emperormummy.silk.core.BatchTask
import com.emperormummy.silk.core.CodecResult
import com.emperormummy.silk.core.DecodeStage
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.core.PickedFile
import com.emperormummy.silk.core.SilkCodec
import com.emperormummy.silk.preview.QueueEntryState
import com.emperormummy.silk.preview.VoiceFileItem
import com.emperormummy.silk.preview.VoiceQueueEntry
import com.emperormummy.silk.preview.VoiceWorkspace
import com.emperormummy.silk.preview.WorkspaceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 解码页面对 UI 暴露的全部状态。UI 只读它，不再持有任何耗时逻辑。 */
data class DecodeUiState(
    /** 待转换队列：从共享 [VoiceWorkspace.transcodeQueue] 投影得到，不在本 ViewModel 另存一份 */
    val tasks: List<BatchTask> = emptyList(),
    val running: Boolean = false,
    val stage: DecodeStage? = null,
    /** 当前文件的进度 */
    val progress: Float? = null,
    /** 整批进度（含已完成文件） */
    val overall: Float? = null,
    /** 正在处理第几个（1 开始），空闲时为 0 */
    val currentIndex: Int = 0,
    /** 本次批量实际要处理的文件数（不含此前已成功的） */
    val batchTotal: Int = 0,
    val message: String? = null,
    val isError: Boolean = false,
    val outputs: List<OutputItem> = emptyList(),
    val loadingOutputs: Boolean = true,
    /** 正在递归扫描用户选中的文件夹 */
    val scanning: Boolean = false,
    /** 解码产物格式：WAV（无损）或 MP3（LAME 最高码率） */
    val format: AudioOutputFormat = AudioOutputFormat.WAV,
    /** 从预览页「发送到转码」跳转过来时的顶部提示 */
    val handoffNotice: String? = null,
) {
    val pendingCount: Int get() = tasks.count { it.status != BatchStatus.Success }

    val canStart: Boolean get() = pendingCount > 0 && !running && !scanning

    val canEditQueue: Boolean get() = !running
}

/**
 * Silk 解码（转码）页 ViewModel。
 *
 * 架构调整（不改变任何转换流程、公开方法与输出格式）：
 * - 文件队列的**唯一数据源**是挂在 Application 上的 [VoiceWorkspace]（与「Silk预览」页共享）；
 *   [DecodeUiState.tasks] 通过 `combine` 从 `transcodeQueue` 实时投影得到，本类不再维护第二份任务列表。
 * - 批量执行仍然逐条调用原有 `codec.decodeToAudio(task.file, format, reserved)`（WAV/MP3 封装、
 *   输出目录、同名避让、原子落盘逻辑一字未改），只是把每条任务的状态/进度写回 Workspace，
 *   因此预览页上的徽标（已发送 → 转码中 → 完成/失败）与这里天然同步。
 */
class DecodeViewModel(application: Application) : AndroidViewModel(application) {

    private val codec = SilkCodec(application.applicationContext)
    private val workspace: VoiceWorkspace =
        (application as? MxApplication)?.voiceWorkspace ?: VoiceWorkspace()

    /** 非队列类状态（运行标志/总体进度/产物列表/格式）；队列本身只存在 Workspace 里。 */
    private val _local = MutableStateFlow(DecodeUiState())

    // 队列投影只在「队列本身或 items」变化时重算；纯进度/局部状态更新只做轻量 copy，
    // 绝不每次 progress 都重新 Uri.parse 和 new 一堆 BatchTask/OutputItem。
    private val projectedTasks = workspace.state
        .map { projectQueueTasks(it) }
        .distinctUntilChanged()

    private val handoffNoticeFlow = workspace.state
        .map { it.handoffNotice }
        .distinctUntilChanged()

    val state: StateFlow<DecodeUiState> = combine(projectedTasks, handoffNoticeFlow, _local) { tasks, notice, local ->
        local.copy(tasks = tasks, handoffNotice = notice)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DecodeUiState())

    private var workJob: Job? = null

    init {
        refreshOutputs()
    }

    // ---------------------------------------------------------------- 队列编辑（全部委托 Workspace）

    /** 系统文件选择器（OpenMultipleDocuments）回调后，把选中的文件批量入队。 */
    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty() || state.value.running) return
        viewModelScope.launch {
            val existingQueue = workspace.snapshot().transcodeQueue.map { it.uriString }.toSet()
            val fresh = uris.distinctBy { it.toString() }.filter { it.toString() !in existingQueue }
            val infos = codec.describeAll(fresh)
            val incoming = infos.map { picked ->
                VoiceFileItem(
                    uriString = picked.uri.toString(),
                    name = picked.name,
                    sizeBytes = picked.sizeBytes,
                    lastModified = 0L,
                )
            }
            workspace.enqueueDirectlyFromPicker(incoming)
            if (incoming.isNotEmpty()) {
                _local.update { it.copy(message = null, isError = false) }
            }
        }
    }

    /**
     * 用户选择了一个**文件夹**：递归取出里面所有 .slk / .silk / .amr 入队。
     */
    fun addTree(treeUri: Uri) {
        if (state.value.running || state.value.scanning) return
        viewModelScope.launch {
            _local.update { it.copy(scanning = true, message = null, isError = false) }
            val files = codec.listTreeFiles(treeUri, SILK_EXTENSIONS)
            val ws = workspace.snapshot()
            val queueUris = ws.transcodeQueue.map { it.uriString }.toSet()
            val itemUris = ws.items.map { it.uriString }.toSet()
            val addedCount = files.count { it.uri.toString() !in queueUris && it.uri.toString() !in itemUris }
            val incoming = files.map {
                VoiceFileItem(
                    uriString = it.uri.toString(),
                    name = it.name,
                    sizeBytes = it.sizeBytes,
                    lastModified = 0L,
                )
            }
            workspace.enqueueDirectlyFromPicker(incoming)
            _local.update {
                it.copy(
                    scanning = false,
                    isError = files.isEmpty() || addedCount == 0,
                    message = when {
                        files.isEmpty() -> "这个文件夹里没有找到 .slk / .silk / .amr 文件"
                        addedCount == 0 -> "文件夹里的 ${files.size} 个文件都已经在队列里了"
                        else -> "已从文件夹加入 $addedCount 个文件"
                    },
                )
            }
        }
    }

    fun setFormat(format: AudioOutputFormat) {
        if (state.value.running) return
        _local.update { it.copy(format = format) }
    }

    fun removeTask(id: Long) {
        if (state.value.running) return
        workspace.removeQueueEntry(id)
    }

    fun clearTasks() {
        if (state.value.running) return
        workspace.clearTranscodeQueue()
        _local.update { it.copy(progress = null, overall = null, currentIndex = 0) }
    }

    fun dismissHandoffNotice() {
        workspace.clearHandoffNotice()
    }

    // ---------------------------------------------------------------- 批量转换（管线不变）

    fun startDecode() {
        val snapshot = state.value
        if (snapshot.running) return
        val wsQueue = workspace.snapshot().transcodeQueue.filter { it.state != QueueEntryState.Success }
        if (wsQueue.isEmpty()) return

        val workItems: List<Pair<VoiceQueueEntry, PickedFile>> = wsQueue.map { entry ->
            val item = workspace.snapshot().items.firstOrNull { it.uriString == entry.uriString }
            val picked = PickedFile(
                uri = Uri.parse(entry.uriString),
                name = item?.name ?: entry.uriString.substringAfterLast('/'),
                sizeBytes = item?.sizeBytes ?: 0L,
            )
            entry to picked
        }

        workJob = viewModelScope.launch {
            workspace.clearHandoffNotice()
            _local.update {
                it.copy(
                    running = true,
                    message = null,
                    isError = false,
                    stage = null,
                    progress = null,
                    overall = 0f,
                    currentIndex = 0,
                    batchTotal = workItems.size,
                )
            }

            val total = workItems.size
            val reserved = HashSet<String>()
            // 开始后即固定格式，避免中途换格式导致同一批产物混有两种封装
            val format = snapshot.format
            var success = 0
            var failed = 0
            var currentTaskId: Long? = null
            // 进度节流：MP3 编码每几 KB 回调一次，若不节流每秒数百次 StateFlow 更新会在主线程刷爆重组
            var lastProgressEmitMs = 0L
            var lastEmittedStage: DecodeStage? = null

            try {
                workItems.forEachIndexed { index, (entry, picked) ->
                    currentTaskId = entry.id
                    _local.update {
                        it.copy(
                            currentIndex = index + 1,
                            stage = DecodeStage.Preparing,
                            progress = 0f,
                            overall = index.toFloat() / total,
                        )
                    }
                    workspace.updateQueueEntry(
                        taskId = entry.id,
                        state = QueueEntryState.Running,
                        progress = 0f,
                        stageLabel = null,
                        message = null,
                    )

                    val result = codec.decodeToAudio(picked, format, reserved) { stage, fraction ->
                        val now = System.currentTimeMillis()
                        val shouldEmit = stage != lastEmittedStage ||
                            fraction == null || fraction >= 1f ||
                            now - lastProgressEmitMs >= PROGRESS_EMIT_INTERVAL_MS
                        if (shouldEmit) {
                            lastProgressEmitMs = now
                            lastEmittedStage = stage
                            _local.update {
                                it.copy(
                                    stage = stage,
                                    progress = fraction,
                                    overall = ((index + (fraction ?: 0f)) / total).coerceIn(0f, 1f),
                                )
                            }
                            workspace.updateQueueEntry(
                                taskId = entry.id,
                                state = QueueEntryState.Running,
                                progress = fraction,
                                stageLabel = stage.label,
                                message = null,
                            )
                        }
                    }

                    when (result) {
                        is CodecResult.Success -> {
                            success++
                            reserved += result.output.name
                            _local.update {
                                it.copy(overall = (index + 1f) / total, progress = null)
                            }
                            workspace.updateQueueEntry(
                                taskId = entry.id,
                                state = QueueEntryState.Success,
                                progress = 1f,
                                stageLabel = null,
                                message = result.output.name,
                                outputPath = result.output.path,
                                outputName = result.output.name,
                                outputSizeBytes = result.output.sizeBytes,
                            )
                        }

                        is CodecResult.Failure -> {
                            failed++
                            _local.update {
                                it.copy(overall = (index + 1f) / total, progress = null)
                            }
                            workspace.updateQueueEntry(
                                taskId = entry.id,
                                state = QueueEntryState.Failed,
                                progress = null,
                                stageLabel = null,
                                message = result.message,
                            )
                        }
                    }
                }

                _local.update {
                    it.copy(
                        running = false,
                        stage = null,
                        progress = null,
                        overall = null,
                        currentIndex = 0,
                        batchTotal = 0,
                        isError = failed > 0,
                        message = summarize("解码", success, failed),
                    )
                }
            } catch (cancel: CancellationException) {
                // 用户主动取消：把正在处理的那一项退回“等待”，方便再次开始
                val id = currentTaskId
                if (id != null) {
                    workspace.updateQueueEntry(
                        taskId = id,
                        state = QueueEntryState.Queued,
                        progress = null,
                        stageLabel = null,
                        message = null,
                    )
                }
                _local.update {
                    it.copy(
                        running = false,
                        stage = null,
                        progress = null,
                        overall = null,
                        currentIndex = 0,
                        batchTotal = 0,
                    )
                }
                throw cancel
            } finally {
                refreshOutputs()
            }
        }
    }

    fun cancelDecode() {
        workJob?.cancel()
        workJob = null
        // 同步把仍在 Running 的条目退回 Queued，避免取消后徽标卡在“转码中”
        workspace.snapshot().transcodeQueue.filter { it.state == QueueEntryState.Running }.forEach { entry ->
            workspace.updateQueueEntry(entry.id, QueueEntryState.Queued, progress = null, stageLabel = null)
        }
        _local.update {
            it.copy(
                running = false,
                stage = null,
                progress = null,
                overall = null,
                currentIndex = 0,
                batchTotal = 0,
                message = "已取消，未完成的文件仍留在队列里",
                isError = false,
            )
        }
    }

    // ---------------------------------------------------------------- 产物

    fun refreshOutputs() {
        viewModelScope.launch {
            _local.update { it.copy(loadingOutputs = true) }
            val items = codec.listOutputs(encode = false)
            _local.update { it.copy(outputs = items, loadingOutputs = false) }
        }
    }

    fun deleteOutput(item: OutputItem) {
        viewModelScope.launch {
            val ok = codec.delete(item)
            if (!ok) {
                _local.update { it.copy(isError = true, message = "删除失败：${item.name}") }
            }
            refreshOutputs()
        }
    }
}

/** 把 Workspace 的队列与元数据投影成现有 UI 组件使用的 [BatchTask]（纯映射，不存状态）。 */
private fun projectQueueTasks(ws: WorkspaceState): List<BatchTask> {
    val itemsByUri = ws.items.associateBy { it.uriString }
    return ws.transcodeQueue.map { entry ->
        val item = itemsByUri[entry.uriString]
        val uriString = entry.uriString
        val output = if (entry.outputPath != null && entry.outputName != null) {
            OutputItem(
                path = entry.outputPath,
                name = entry.outputName,
                sizeBytes = entry.outputSizeBytes ?: 0L,
                lastModified = 0L,
            )
        } else {
            null
        }
        BatchTask(
            id = entry.id,
            file = PickedFile(
                uri = Uri.parse(uriString),
                name = item?.name ?: uriString.substringAfterLast('/'),
                sizeBytes = item?.sizeBytes ?: 0L,
            ),
            status = when (entry.state) {
                QueueEntryState.Queued -> BatchStatus.Pending
                QueueEntryState.Running -> BatchStatus.Running
                QueueEntryState.Success -> BatchStatus.Success
                QueueEntryState.Failed -> BatchStatus.Failed
            },
            progress = entry.progress,
            stage = entry.stageLabel,
            message = entry.message,
            output = output,
        )
    }
}

/** 批量结束后的统一文案。 */
internal fun summarize(action: String, success: Int, failed: Int): String = when {
    failed == 0 -> "${action}完成：共 $success 个文件"
    success == 0 -> "${action}失败：$failed 个文件都没能转换"
    else -> "${action}结束：成功 $success 个，失败 $failed 个"
}

/** 文件夹扫描时认作 Silk 的扩展名 */
private val SILK_EXTENSIONS = setOf("slk", "silk", "amr")

/** 转码进度最小发射间隔（ms）：兼顾进度条流畅与主线程帧预算。 */
private const val PROGRESS_EMIT_INTERVAL_MS = 80L
