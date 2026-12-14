package com.emperormummy.silk.ui.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.emperormummy.silk.core.AudioOutputFormat
import com.emperormummy.silk.core.BatchStatus
import com.emperormummy.silk.core.BatchTask
import com.emperormummy.silk.core.CodecResult
import com.emperormummy.silk.core.DecodeStage
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.core.SilkCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 解码页面对 UI 暴露的全部状态。UI 只读它，不再持有任何耗时逻辑。 */
data class DecodeUiState(
    /** 待转换队列（支持多选，顺序处理） */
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
) {
    val pendingCount: Int get() = tasks.count { it.status != BatchStatus.Success }

    val canStart: Boolean get() = pendingCount > 0 && !running && !scanning

    val canEditQueue: Boolean get() = !running
}

class DecodeViewModel(application: Application) : AndroidViewModel(application) {

    private val codec = SilkCodec(application.applicationContext)

    private val _state = MutableStateFlow(DecodeUiState())
    val state: StateFlow<DecodeUiState> = _state.asStateFlow()

    private var workJob: Job? = null
    private var idSeed = 0L

    init {
        refreshOutputs()
    }

    // ---------------------------------------------------------------- 队列编辑

    /** 系统文件选择器（OpenMultipleDocuments）回调后，把选中的文件批量入队。 */
    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.running) return
        viewModelScope.launch {
            val existing = _state.value.tasks.map { it.file.uri.toString() }.toMutableSet()
            val fresh = uris.distinctBy { it.toString() }.filter { existing.add(it.toString()) }
            if (fresh.isEmpty()) return@launch
            val infos = codec.describeAll(fresh)
            val added = infos.map { BatchTask(id = idSeed++, file = it) }
            _state.update {
                it.copy(
                    tasks = it.tasks + added,
                    message = null,
                    isError = false,
                )
            }
        }
    }

    /**
     * 用户选择了一个**文件夹**：递归取出里面所有 .slk / .silk / .amr 入队。
     * 目录通常很大，所以先置 scanning 让界面显示"正在扫描"，扫描完再放开。
     */
    fun addTree(treeUri: Uri) {
        if (_state.value.running || _state.value.scanning) return
        viewModelScope.launch {
            _state.update { it.copy(scanning = true, message = null, isError = false) }
            val files = codec.listTreeFiles(treeUri, SILK_EXTENSIONS)
            val existing = _state.value.tasks.map { it.file.uri.toString() }.toMutableSet()
            val added = files.filter { existing.add(it.uri.toString()) }
                .map { BatchTask(id = idSeed++, file = it) }
            _state.update {
                it.copy(
                    tasks = it.tasks + added,
                    scanning = false,
                    isError = added.isEmpty(),
                    message = when {
                        files.isEmpty() -> "这个文件夹里没有找到 .slk / .silk / .amr 文件"
                        added.isEmpty() -> "文件夹里的 ${files.size} 个文件都已经在队列里了"
                        else -> "已从文件夹加入 ${added.size} 个文件"
                    },
                )
            }
        }
    }

    fun setFormat(format: AudioOutputFormat) {
        if (_state.value.running) return
        _state.update { it.copy(format = format) }
    }

    fun removeTask(id: Long) {
        if (_state.value.running) return
        _state.update { it.copy(tasks = it.tasks.filterNot { task -> task.id == id }) }
    }

    fun clearTasks() {
        if (_state.value.running) return
        _state.update { it.copy(tasks = emptyList(), progress = null, overall = null, currentIndex = 0) }
    }

    // ---------------------------------------------------------------- 批量转换

    fun startDecode() {
        val snapshot = _state.value
        if (snapshot.running) return
        val queue = snapshot.tasks.filter { it.status != BatchStatus.Success }
        if (queue.isEmpty()) return

        workJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    running = true,
                    message = null,
                    isError = false,
                    stage = null,
                    progress = null,
                    overall = 0f,
                    currentIndex = 0,
                    batchTotal = queue.size,
                )
            }

            val total = queue.size
            val reserved = HashSet<String>()
            // 开始后即固定格式，避免中途换格式导致同一批产物混有两种封装
            val format = snapshot.format
            var success = 0
            var failed = 0
            var currentId: Long? = null

            try {
                queue.forEachIndexed { index, task ->
                    currentId = task.id
                    _state.update { st ->
                        st.copy(
                            currentIndex = index + 1,
                            stage = DecodeStage.Preparing,
                            progress = 0f,
                            overall = index.toFloat() / total,
                            tasks = st.tasks.map {
                                if (it.id == task.id) {
                                    it.copy(status = BatchStatus.Running, progress = 0f, stage = null, message = null)
                                } else {
                                    it
                                }
                            },
                        )
                    }

                    val result = codec.decodeToAudio(task.file, format, reserved) { stage, fraction ->
                        _state.update { st ->
                            st.copy(
                                stage = stage,
                                progress = fraction,
                                overall = ((index + (fraction ?: 0f)) / total).coerceIn(0f, 1f),
                                tasks = st.tasks.map {
                                    if (it.id == task.id) {
                                        it.copy(
                                            status = BatchStatus.Running,
                                            progress = fraction,
                                            stage = stage.label,
                                        )
                                    } else {
                                        it
                                    }
                                },
                            )
                        }
                    }

                    when (result) {
                        is CodecResult.Success -> {
                            success++
                            reserved += result.output.name
                            _state.update { st ->
                                st.copy(
                                    overall = (index + 1f) / total,
                                    progress = null,
                                    tasks = st.tasks.map {
                                        if (it.id == task.id) {
                                            it.copy(
                                                status = BatchStatus.Success,
                                                progress = 1f,
                                                stage = null,
                                                message = result.output.name,
                                                output = result.output,
                                            )
                                        } else {
                                            it
                                        }
                                    },
                                )
                            }
                        }

                        is CodecResult.Failure -> {
                            failed++
                            _state.update { st ->
                                st.copy(
                                    overall = (index + 1f) / total,
                                    progress = null,
                                    tasks = st.tasks.map {
                                        if (it.id == task.id) {
                                            it.copy(
                                                status = BatchStatus.Failed,
                                                progress = null,
                                                stage = null,
                                                message = result.message,
                                            )
                                        } else {
                                            it
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                _state.update {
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
                // 用户主动取消：把正在处理的那一项退回"等待"，方便再次开始
                val id = currentId
                _state.update { st ->
                    st.copy(
                        running = false,
                        stage = null,
                        progress = null,
                        overall = null,
                        currentIndex = 0,
                        batchTotal = 0,
                        tasks = st.tasks.map {
                            if (id != null && it.id == id && it.status == BatchStatus.Running) {
                                it.copy(status = BatchStatus.Pending, progress = null, stage = null)
                            } else {
                                it
                            }
                        },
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
        _state.update {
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
            _state.update { it.copy(loadingOutputs = true) }
            val items = codec.listOutputs(encode = false)
            _state.update { it.copy(outputs = items, loadingOutputs = false) }
        }
    }

    fun deleteOutput(item: OutputItem) {
        viewModelScope.launch {
            val ok = codec.delete(item)
            if (!ok) {
                _state.update { it.copy(isError = true, message = "删除失败：${item.name}") }
            }
            refreshOutputs()
        }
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
