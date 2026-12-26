package com.emperormummy.silk.preview

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 预览列表项状态徽标（与转码队列状态实时同步）。 */
enum class VoiceItemStatus(val label: String) {
    PendingPreview("未发送"),
    Sent("已发送"),
    Transcoding("转码中"),
    Done("完成"),
    Failed("失败"),
    Undecodable("不可解码"),
}

/** 共享文件列表项（URI 用字符串存储，纯 JVM 无 Android 依赖）。 */
data class VoiceFileItem(
    val uriString: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
    /** 已解析（选中预览或命中元数据）后的精确时长；未选中且未解码过的列表项保持 null，显示 `--:--` */
    val durationMs: Long? = null,
    val status: VoiceItemStatus = VoiceItemStatus.PendingPreview,
    val decodable: Boolean = true,
    val unsupportedReason: String? = null,
    val formatLabel: String? = null,
)

/** 转码队列条目内部的执行状态（与 `BatchStatus` 一一对应）。 */
enum class QueueEntryState { Queued, Running, Success, Failed }

/** 转码队列中的一个条目。预览页和转码页都从这一个列表投影状态。 */
data class VoiceQueueEntry(
    val id: Long,
    val uriString: String,
    val state: QueueEntryState = QueueEntryState.Queued,
    val progress: Float? = null,
    val stageLabel: String? = null,
    val message: String? = null,
    val outputPath: String? = null,
    val outputName: String? = null,
    val outputSizeBytes: Long? = null,
)

data class WorkspaceState(
    val items: List<VoiceFileItem> = emptyList(),
    val previewSelection: String? = null,
    /**
     * 显式定位预览的请求序号：用户从转码页点「预览」时即使 URI 与当前选中项相同也递增，
     * 预览页据此判断是否需要恢复播放器/重试，而不依赖 `distinctUntilChanged` 漏掉同 URI。
     */
    val previewFocusToken: Long = 0L,
    val transcodeQueue: List<VoiceQueueEntry> = emptyList(),
    /** 转码页顶部提示横幅文案（如“已添加 1 个文件，确认后开始”或“已在转码队列”） */
    val handoffNotice: String? = null,
)

data class AddFilesResult(
    val added: Int,
    val duplicates: Int,
    val overflow: Int,
)

data class SendResult(
    val added: Int,
    val duplicates: Int,
    val skippedUndecodable: Int,
)

/**
 * 预览页与转码页的**单一数据源（Workspace / Repository）**。
 *
 * 挂载在 [com.emperormummy.silk.MxApplication] 上作为进程内单例（随进程存在，
 * Activity 返回栈切换 / 页面进出都不丢队列）。纯 JVM 实现：
 * - 所有写操作在内部 `lock` 下原子完成再写回 `StateFlow.value`（不用带副作用的 CAS lambda，避免重入副作用）；
 * - `transcodeQueue` 只存队列执行状态，展示名称/大小通过 URI 关联 `items`，不复制文件元数据。
 */
class VoiceWorkspace(private val maxBatchFiles: Int = DEFAULT_MAX_BATCH_FILES) {

    private val lock = Any()
    private val idSeed = AtomicLong(1L)
    private val _state = MutableStateFlow(WorkspaceState())

    val state: StateFlow<WorkspaceState> = _state.asStateFlow()

    fun snapshot(): WorkspaceState = _state.value

    /**
     * 把新选中的文件加入工作集（用于预览或直接进入转码页添加的文件）。按 URI 去重（幂等）。
     * 单次最多加入 [maxCount]（默认 [DEFAULT_MAX_BATCH_FILES] = 200）个，超出的数量通过
     * [AddFilesResult.overflow] 返回供 UI 提示分批添加。
     */
    fun addPreviewFiles(incoming: List<VoiceFileItem>, maxCount: Int = maxBatchFiles): AddFilesResult =
        addFilesInternal(incoming, maxCount, selectDefault = true)

    private fun addFilesInternal(
        incoming: List<VoiceFileItem>,
        maxCount: Int,
        selectDefault: Boolean,
    ): AddFilesResult = synchronized(lock) {
        val distinct = incoming.distinctBy { it.uriString }
        val capped = distinct.take(maxCount.coerceAtLeast(1))
        val overflow = (distinct.size - capped.size).coerceAtLeast(0)
        val cur = _state.value
        val existingByUri = cur.items.associateBy { it.uriString }
        var added = 0
        var duplicates = 0
        val merged = LinkedHashMap<String, VoiceFileItem>()
        cur.items.forEach { merged[it.uriString] = it }

        capped.forEach { item ->
            val old = existingByUri[item.uriString]
            if (old == null) {
                added++
                merged[item.uriString] = item.copy(status = initialStatus(item))
            } else {
                // 已在工作集：保留已有状态与已算出的时长，仅刷新可能变化的名称/大小/mtime
                duplicates++
                merged[item.uriString] = old.copy(
                    name = item.name.ifBlank { old.name },
                    sizeBytes = if (item.sizeBytes > 0L) item.sizeBytes else old.sizeBytes,
                    lastModified = if (item.lastModified > 0L) item.lastModified else old.lastModified,
                    decodable = item.decodable,
                    unsupportedReason = item.unsupportedReason ?: old.unsupportedReason,
                    formatLabel = item.formatLabel ?: old.formatLabel,
                )
            }
        }

        val curSelection = cur.previewSelection
        val newSelection = if (selectDefault) {
            curSelection ?: capped.firstOrNull()?.uriString ?: merged.keys.firstOrNull()
        } else {
            curSelection
        }
        val newItems = merged.values.toList()
        if (newItems != cur.items || newSelection != curSelection) {
            _state.value = cur.copy(items = newItems, previewSelection = newSelection)
        }
        AddFilesResult(added = added, duplicates = duplicates, overflow = overflow)
    }

    /**
     * 转码页直接选文件/文件夹入队：同样写入共享 `items` 和 `transcodeQueue`（按 URI 幂等），
     * 保证两个页面永远只有这一份文件列表与队列。不写 handoffNotice（它不是从预览跳转过来的）。
     */
    fun enqueueDirectlyFromPicker(incoming: List<VoiceFileItem>, maxCount: Int = maxBatchFiles): AddFilesResult =
        synchronized(lock) {
            // 转码页直接选文件入队只共享 items，不改变预览页当前选中的文件（避免后台触发预览解码）
            val addRes = addFilesInternal(incoming, maxCount, selectDefault = false)
            val cur = _state.value
            val itemsByUri = cur.items.associateBy { it.uriString }
            val queueUris = cur.transcodeQueue.map { it.uriString }.toMutableSet()
            val newEntries = cur.transcodeQueue.toMutableList()
            val toQueue = incoming.map { it.uriString }.distinct().take(maxCount.coerceAtLeast(1))
            var queuedNow = 0
            val queuedIds = HashSet<String>()
            toQueue.forEach { uri ->
                val item = itemsByUri[uri]
                if (item != null && item.decodable && queueUris.add(uri)) {
                    newEntries += VoiceQueueEntry(id = idSeed.getAndIncrement(), uriString = uri)
                    queuedNow++
                    queuedIds += uri
                }
            }
            val newItems = cur.items.map { item ->
                if (item.uriString in queuedIds) item.copy(status = VoiceItemStatus.Sent) else item
            }
            _state.value = cur.copy(items = newItems, transcodeQueue = newEntries)
            addRes.copy(added = addRes.added + queuedNow)
        }

    fun selectPreview(uriString: String?) = synchronized(lock) {
        val cur = _state.value
        if (cur.previewSelection == uriString && uriString == null) return@synchronized
        _state.value = cur.copy(
            previewSelection = uriString,
            previewFocusToken = cur.previewFocusToken + 1L,
        )
    }

    /** 转码页「跳回预览」显式定位入口：总是递增焦点令牌，让预览页能恢复/重试。 */
    fun focusPreview(uriString: String) = selectPreview(uriString)

    /** 回填选中文件的解析元数据（时长/格式/可解码性/失败原因），不改变其队列状态。 */
    fun updateFileMetadata(
        uriString: String,
        durationMs: Long?,
        formatLabel: String?,
        decodable: Boolean,
        unsupportedReason: String? = null,
        previewFailed: Boolean = false,
    ) = synchronized(lock) {
        val cur = _state.value
        val newItems = cur.items.map { item ->
            if (item.uriString != uriString) item else {
                val newStatus = when {
                    !decodable -> VoiceItemStatus.Undecodable
                    item.status == VoiceItemStatus.Undecodable && decodable -> VoiceItemStatus.PendingPreview
                    previewFailed && item.status !in QUEUED_STATUSES -> item.status
                    else -> item.status
                }
                item.copy(
                    durationMs = durationMs ?: item.durationMs,
                    formatLabel = formatLabel ?: item.formatLabel,
                    decodable = decodable,
                    unsupportedReason = unsupportedReason,
                    status = newStatus,
                )
            }
        }
        if (newItems != cur.items) {
            _state.value = cur.copy(items = newItems)
        }
    }

    /**
     * 「发送到转码」核心操作（幂等）：
     * - 已在 [WorkspaceState.transcodeQueue] 中的 URI 记为 `duplicates`，不会重复入队，也不改变队列顺序；
     * - 未入队且可解码的 URI 追加到队列并打上 `已发送` 徽标（即使它之前是 `完成`/`失败`，重新发送会重新开始）；
     * - 不可解码项（如标准 AMR-NB/WB）跳过并计入 `skippedUndecodable`；
     * - 若 `added > 0`，写入 `handoffNotice = "已添加 N 个文件，确认后开始"`。
     */
    fun sendToTranscode(uris: Collection<String>): SendResult = synchronized(lock) {
        val cur = _state.value
        val itemsByUri = cur.items.associateBy { it.uriString }
        val queuedUris = cur.transcodeQueue.map { it.uriString }.toMutableSet()
        val newEntries = cur.transcodeQueue.toMutableList()

        var added = 0
        var duplicates = 0
        var skipped = 0
        val newlyAddedSet = HashSet<String>()

        uris.distinct().forEach { uri ->
            val item = itemsByUri[uri]
            if (item == null || !item.decodable || item.status == VoiceItemStatus.Undecodable) {
                skipped++
                return@forEach
            }
            if (!queuedUris.add(uri)) {
                duplicates++
            } else {
                added++
                newlyAddedSet += uri
                newEntries += VoiceQueueEntry(id = idSeed.getAndIncrement(), uriString = uri)
            }
        }

        val newItems = cur.items.map { item ->
            if (item.uriString in newlyAddedSet) item.copy(status = VoiceItemStatus.Sent) else item
        }
        val notice = when {
            added > 0 -> buildString {
                append("已添加 $added 个文件，确认后开始")
                if (duplicates > 0) append("（另有 $duplicates 个已在转码队列）")
            }
            duplicates > 0 -> "已在转码队列"
            else -> null
        }
        _state.value = cur.copy(
            items = newItems,
            transcodeQueue = newEntries,
            handoffNotice = notice ?: cur.handoffNotice,
        )
        SendResult(added = added, duplicates = duplicates, skippedUndecodable = skipped)
    }

    fun clearHandoffNotice() = synchronized(lock) {
        if (_state.value.handoffNotice != null) {
            _state.value = _state.value.copy(handoffNotice = null)
        }
    }

    fun setHandoffNotice(message: String?) = synchronized(lock) {
        _state.value = _state.value.copy(handoffNotice = message)
    }

    fun removeQueueEntry(taskId: Long) = synchronized(lock) {
        val cur = _state.value
        val removed = cur.transcodeQueue.firstOrNull { it.id == taskId } ?: return@synchronized
        val remaining = cur.transcodeQueue.filterNot { it.id == taskId }
        val newItems = resetRemovedStatuses(cur.items, setOf(removed.uriString))
        _state.value = cur.copy(items = newItems, transcodeQueue = remaining)
    }

    fun clearTranscodeQueue() = synchronized(lock) {
        val cur = _state.value
        val removedUris = cur.transcodeQueue.map { it.uriString }.toSet()
        _state.value = cur.copy(
            transcodeQueue = emptyList(),
            items = resetRemovedStatuses(cur.items, removedUris),
            handoffNotice = null,
        )
    }

    /** 转码开始/进度/成功/失败/取消时由 DecodeViewModel 写回，自动同步预览页徽标。 */
    fun updateQueueEntry(
        taskId: Long,
        state: QueueEntryState,
        progress: Float? = null,
        stageLabel: String? = null,
        message: String? = null,
        outputPath: String? = null,
        outputName: String? = null,
        outputSizeBytes: Long? = null,
    ) = synchronized(lock) {
        val cur = _state.value
        val target = cur.transcodeQueue.firstOrNull { it.id == taskId } ?: return@synchronized
        val updated = target.copy(
            state = state,
            progress = progress,
            stageLabel = stageLabel,
            message = message,
            outputPath = outputPath,
            outputName = outputName,
            outputSizeBytes = outputSizeBytes,
        )
        val newEntries = cur.transcodeQueue.map { if (it.id == taskId) updated else it }
        val newStatus = when (state) {
            QueueEntryState.Queued -> VoiceItemStatus.Sent
            QueueEntryState.Running -> VoiceItemStatus.Transcoding
            QueueEntryState.Success -> VoiceItemStatus.Done
            QueueEntryState.Failed -> VoiceItemStatus.Failed
        }
        val newItems = cur.items.map { item ->
            if (item.uriString == target.uriString) item.copy(status = newStatus) else item
        }
        if (newItems != cur.items || newEntries != cur.transcodeQueue) {
            _state.value = cur.copy(items = newItems, transcodeQueue = newEntries)
        }
    }

    /** 查询队列中某 URI 对应条目是否还存在（供 UI 判断“已在转码队列”）。 */
    fun isInTranscodeQueue(uriString: String): Boolean =
        _state.value.transcodeQueue.any { it.uriString == uriString }

    private fun initialStatus(item: VoiceFileItem): VoiceItemStatus =
        if (!item.decodable) VoiceItemStatus.Undecodable else item.status

    private fun resetRemovedStatuses(
        items: List<VoiceFileItem>,
        removedUris: Set<String>,
    ): List<VoiceFileItem> = items.map { item ->
        if (item.uriString in removedUris) {
            val s = when {
                !item.decodable || item.status == VoiceItemStatus.Undecodable -> VoiceItemStatus.Undecodable
                item.status == VoiceItemStatus.Done -> VoiceItemStatus.Done // 已完成的事实保留，但已不在队列，可再次发送
                else -> VoiceItemStatus.PendingPreview
            }
            item.copy(status = s)
        } else {
            item
        }
    }

    companion object {
        const val DEFAULT_MAX_BATCH_FILES = 200
        private val QUEUED_STATUSES = setOf(
            VoiceItemStatus.Sent,
            VoiceItemStatus.Transcoding,
            VoiceItemStatus.Done,
            VoiceItemStatus.Failed,
        )
    }
}
