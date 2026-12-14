package com.emperormummy.silk.ui.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.emperormummy.silk.core.BatchStatus
import com.emperormummy.silk.core.BatchTask
import com.emperormummy.silk.core.CodecResult
import com.emperormummy.silk.core.EncodeOptions
import com.emperormummy.silk.core.EncodeStage
import com.emperormummy.silk.core.OutputFormat
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.core.SilkCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 编码页面对 UI 暴露的全部状态。 */
data class EncodeUiState(
    val tasks: List<BatchTask> = emptyList(),
    val options: EncodeOptions = EncodeOptions(),
    val running: Boolean = false,
    val stage: EncodeStage? = null,
    val progress: Float? = null,
    val overall: Float? = null,
    val currentIndex: Int = 0,
    /** 本次批量实际要处理的文件数（不含此前已成功的） */
    val batchTotal: Int = 0,
    val message: String? = null,
    val isError: Boolean = false,
    val outputs: List<OutputItem> = emptyList(),
    val loadingOutputs: Boolean = true,
    /** 正在递归扫描用户选中的文件夹 */
    val scanning: Boolean = false,
) {
    val pendingCount: Int get() = tasks.count { it.status != BatchStatus.Success }

    val canStart: Boolean get() = pendingCount > 0 && !running && !scanning

    val canEditQueue: Boolean get() = !running
}

class EncodeViewModel(application: Application) : AndroidViewModel(application) {

    private val codec = SilkCodec(application.applicationContext)

    private val _state = MutableStateFlow(EncodeUiState())
    val state: StateFlow<EncodeUiState> = _state.asStateFlow()

    private var workJob: Job? = null
    private var idSeed = 0L

    init {
        refreshOutputs()
    }

    // ---------------------------------------------------------------- 队列编辑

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
     * 用户选择了一个**文件夹**：递归取出里面所有音频文件入队。
     */
    fun addTree(treeUri: Uri) {
        if (_state.value.running || _state.value.scanning) return
        viewModelScope.launch {
            _state.update { it.copy(scanning = true, message = null, isError = false) }
            val files = codec.listTreeFiles(treeUri, AUDIO_EXTENSIONS)
            val existing = _state.value.tasks.map { it.file.uri.toString() }.toMutableSet()
            val added = files.filter { existing.add(it.uri.toString()) }
                .map { BatchTask(id = idSeed++, file = it) }
            _state.update {
                it.copy(
                    tasks = it.tasks + added,
                    scanning = false,
                    isError = added.isEmpty(),
                    message = when {
                        files.isEmpty() -> "这个文件夹里没有找到可识别的音频文件"
                        added.isEmpty() -> "文件夹里的 ${files.size} 个文件都已经在队列里了"
                        else -> "已从文件夹加入 ${added.size} 个文件"
                    },
                )
            }
        }
    }

    fun removeTask(id: Long) {
        if (_state.value.running) return
        _state.update { it.copy(tasks = it.tasks.filterNot { task -> task.id == id }) }
    }

    fun clearTasks() {
        if (_state.value.running) return
        _state.update { it.copy(tasks = emptyList(), progress = null, overall = null, currentIndex = 0) }
    }

    // ---------------------------------------------------------------- 参数

    fun setSampleRate(hz: Int) {
        if (_state.value.running) return
        _state.update { it.copy(options = it.options.copy(sampleRate = hz)) }
    }

    fun setBitRate(bps: Int) {
        if (_state.value.running) return
        _state.update { it.copy(options = it.options.copy(bitRate = bps)) }
    }

    fun setTencent(enabled: Boolean) {
        if (_state.value.running) return
        _state.update { it.copy(options = it.options.copy(tencent = enabled)) }
    }

    /** 切换输出后缀（.slk / .amr），只影响文件扩展名。 */
    fun setFormat(format: OutputFormat) {
        if (_state.value.running) return
        _state.update { it.copy(options = it.options.copy(format = format)) }
    }

    // ---------------------------------------------------------------- 批量转换

    fun startEncode() {
        val snapshot = _state.value
        if (snapshot.running) return
        val queue = snapshot.tasks.filter { it.status != BatchStatus.Success }
        if (queue.isEmpty()) return
        val options = snapshot.options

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
            var success = 0
            var failed = 0
            var currentId: Long? = null

            try {
                queue.forEachIndexed { index, task ->
                    currentId = task.id
                    _state.update { st ->
                        st.copy(
                            currentIndex = index + 1,
                            stage = EncodeStage.Reading,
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

                    val result = codec.encodeToSilk(task.file, options, reserved) { stage, fraction ->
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
                        message = summarize("编码", success, failed),
                    )
                }
            } catch (cancel: CancellationException) {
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

    fun cancelEncode() {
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
            val items = codec.listOutputs(encode = true)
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

/** 文件夹扫描时认作音频的扩展名 */
private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "flac", "m4a", "aac", "ogg", "opus", "wma", "mp4")
