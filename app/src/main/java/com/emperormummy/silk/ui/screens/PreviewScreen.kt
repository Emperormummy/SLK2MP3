package com.emperormummy.silk.ui.screens

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.preview.PreviewDecoderSpec
import com.emperormummy.silk.preview.VoiceFileItem
import com.emperormummy.silk.preview.VoiceItemStatus
import com.emperormummy.silk.preview.VoiceMetrics
import com.emperormummy.silk.preview.WaveformAnalyzer
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.GlassScaffold
import com.emperormummy.silk.ui.components.MiuixSymbol
import com.emperormummy.silk.ui.components.StatusBanner
import com.emperormummy.silk.ui.components.overScrollVertical
import com.emperormummy.silk.ui.vm.PreviewPhase
import com.emperormummy.silk.ui.vm.PreviewUiState
import com.emperormummy.silk.ui.vm.PreviewViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin
import kotlinx.coroutines.flow.StateFlow
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.ExpandLess
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore1
import top.yukonga.miuix.kmp.icon.symbol.MultiSelect
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.SoundWave
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 播放头竖线与当前播放时间使用的红色，深浅主题下都醒目。 */
private val PlaybackRed: Color = Color(0xFFE53935)

/** 已播放波形染色的一整条彩虹色板（从左到右一条完整彩虹：红→橙→黄→绿→青→蓝→紫）。 */
private val WaveformRainbowColors: List<Color> = listOf(
    Color(0xFFFF3B30), // 红
    Color(0xFFFF9500), // 橙
    Color(0xFFFFCC00), // 黄
    Color(0xFF34C759), // 绿
    Color(0xFF32ADE6), // 青
    Color(0xFF007AFF), // 蓝
    Color(0xFFAF52DE), // 紫
)

/**
 * 「Silk预览」页：主从式语音预览 + 发送到转码。
 *
 * 性能约束（针对 Redmi K50 等高刷屏）：
 * - 播放位置 [PreviewViewModel.positionMs] 只在播放时间小组件和波形 Canvas 的 **draw 阶段**读取，
 *   每秒 20 次的位置跳动不会触发列表卡、详情卡、底栏或整页重组；
 * - 波形条只在「基础包络 / 画布尺寸」变化时预生成一次 `Path`，每帧只画 2 次 `drawPath` + `clipRect`
 *   + 1 根播放头直线，绝不在每帧 `resample` 分配上千个对象或循环几百次 `drawRoundRect`；
 * - 顶栏 `isContentScrolled` 用 `derivedStateOf` 跨阈值才翻转，滚动每一像素不重组玻璃顶栏。
 */
@Composable
fun PreviewScreen(
    dark: Boolean,
    onBack: () -> Unit,
    onOpenTranscode: () -> Unit,
    viewModel: PreviewViewModel = viewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val wsState by viewModel.workspaceState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 进入预览组合或选中文件变化时才同步加载（预览页不可见期间绝不在后台偷跑解码/复制）。
    // 若选中文件在内存中已就绪，ViewModel 内部直接返回，零重组、零磁盘 IO，第 0 帧即原波形。
    LaunchedEffect(viewModel, wsState.previewSelection) {
        viewModel.syncWorkspaceSelection(wsState.previewSelection)
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            viewModel.addUrisToPreview(uris)
        }
    }

    // 生命周期与系统耳机拔出处理：切后台释放 AudioTrack、耳机拔出即暂停
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onLifecyclePause() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onLifecycleStop() }
    DisposableEffect(viewModel, context) {
        val noisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    viewModel.pausePlayback()
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            runCatching { context.unregisterReceiver(noisyReceiver) }
            viewModel.onScreenDisposed()
        }
    }

    val scrollBehavior = MiuixScrollBehavior()
    val middleScroll = rememberScrollState()
    val contentScrolled by remember {
        derivedStateOf { middleScroll.value > 2 || scrollBehavior.state.overscrollOffset < -1f }
    }

    GlassScaffold(
        dark = dark,
        topBar = { pageBackdrop ->
            GlassTopAppBar(
                title = "Silk预览",
                backdrop = pageBackdrop,
                isContentScrolled = contentScrolled,
                scrollBehavior = scrollBehavior,
                progressiveBlur = true,
                expandable = false,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        MiuixSymbol(
                            symbol = MiuixIcons.Symbol.Back,
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    GlassIconButton(
                        onClick = viewModel::toggleSelectionMode,
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        MiuixSymbol(
                            symbol = MiuixIcons.Symbol.MultiSelect,
                            contentDescription = if (ui.selectionMode) "退出多选" else "多选",
                            tint = if (ui.selectionMode) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                        )
                    }
                    GlassIconButton(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        MiuixSymbol(
                            symbol = MiuixIcons.Symbol.Add,
                            contentDescription = "选择文件",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { backdrop, inner ->
        val layoutDirection = LocalLayoutDirection.current
        val startPad = inner.calculateStartPadding(layoutDirection) + 16.dp
        val endPad = inner.calculateEndPadding(layoutDirection) + 16.dp

        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(start = startPad, end = endPad),
            ) {
                Spacer(Modifier.height(inner.calculateTopPadding() + 8.dp))

                ui.message?.let { msg ->
                    StatusBanner(message = msg, isError = ui.isErrorMessage, dark = dark)
                    Spacer(Modifier.height(8.dp))
                }

                if (wsState.items.isEmpty()) {
                    EmptyWorkspaceState(
                        backdrop = backdrop,
                        dark = dark,
                        onPick = { picker.launch(arrayOf("*/*")) },
                    )
                } else {
                    FileMasterListCard(
                        backdrop = backdrop,
                        dark = dark,
                        items = wsState.items,
                        selectedUri = ui.selectedUri,
                        selectionMode = ui.selectionMode,
                        checkedUris = ui.checkedUris,
                        onSelect = { item ->
                            // 多选模式下点击整行只切换勾选，不切换当前预览；普通模式才切换预览
                            if (ui.selectionMode) viewModel.toggleChecked(item.uriString)
                            else viewModel.selectFile(item.uriString)
                        },
                        onToggleCheck = { viewModel.toggleChecked(it.uriString) },
                        onToggleSelectAll = viewModel::toggleSelectAll,
                    )

                    Spacer(Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(middleScroll),
                    ) {
                        WaveformPlayerCard(
                            ui = ui,
                            positionMsFlow = viewModel.positionMs,
                            dark = dark,
                            backdrop = backdrop,
                            onTogglePlay = viewModel::togglePlayPause,
                            onSeekFraction = viewModel::seekToFraction,
                            onSeekBy = viewModel::seekBy,
                            onCancelLoading = viewModel::cancelLoading,
                            onRetry = viewModel::retry,
                        )

                        Spacer(Modifier.height(12.dp))

                        FileDetailsCard(
                            ui = ui,
                            backdrop = backdrop,
                            dark = dark,
                            uriString = ui.selectedUri.orEmpty(),
                        )

                        // 给右下角 FAB 留出完整悬浮空间，滚动到底时详情卡文字不会被按钮遮挡
                        Spacer(Modifier.height(inner.calculateBottomPadding() + 96.dp))
                    }
                }
            }

            // 右下角唯一发送入口：输入文件后再显示，蓝底白字，无独立底栏
            val canSend = if (ui.selectionMode) {
                ui.checkedUris.isNotEmpty()
            } else {
                ui.decodable && ui.phase != PreviewPhase.Loading
            }
            if (wsState.items.isNotEmpty() && ui.selectedUri != null) {
                FloatingActionButton(
                    onClick = {
                        if (!canSend) return@FloatingActionButton
                        val res = viewModel.sendToTranscode()
                        when {
                            res.added > 0 -> onOpenTranscode()
                            res.duplicates > 0 -> {
                                Toast.makeText(
                                    context,
                                    "已在转码队列（${res.duplicates} 个文件未重复添加）",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            res.skippedUndecodable > 0 -> {
                                Toast.makeText(context, "所选文件不可解码，未加入转码队列", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = inner.calculateBottomPadding() + 20.dp),
                    shape = RoundedCornerShape(50),
                    containerColor = if (canSend) {
                        MiuixTheme.colorScheme.primary
                    } else {
                        MiuixTheme.colorScheme.disabledSecondaryVariant
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MiuixSymbol(
                            symbol = MiuixIcons.Symbol.Send,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = Color.White,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (ui.selectionMode) "发送选中 (${ui.checkedUris.size})" else "发送到解码",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------
// 空状态
// ------------------------------------------------------------------------------------

@Composable
private fun EmptyWorkspaceState(
    backdrop: LayerBackdrop,
    dark: Boolean,
    onPick: () -> Unit,
) {
    GlassPanel(
        backdrop = backdrop,
        dark = dark,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MiuixSymbol(
                symbol = MiuixIcons.Symbol.SoundWave,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(10.dp))
            Text(text = "语音预览", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "选择 .slk / .silk 或内容为 SILK 的 .amr 语音文件，查看波形、文件详情并直接试听 PCM。",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "注：标准 AMR-NB / AMR-WB（#!AMR 头）不在现有解码器支持范围内，仅展示信息、不可解码。",
                fontSize = 10.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onPick,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("选择文件", fontSize = 14.sp) }
        }
    }
}

// ------------------------------------------------------------------------------------
// 顶部文件主列表（标题 + 多选勾选，列表内滚动不外溢到整页）
// ------------------------------------------------------------------------------------

/**
 * 列表区域嵌套滚动拦截器：子 LazyColumn 滚完后剩余的纵向位移与惯性速度在这里全部消费掉，
 * 不再向上传给页面滚动容器，避免在文件列表里上下滑动时误触整个页面滚动。
 */
private val ListScrollContainment = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset =
        Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(0f, available.y)
}

@Composable
private fun FileMasterListCard(
    backdrop: LayerBackdrop,
    dark: Boolean,
    items: List<VoiceFileItem>,
    selectedUri: String?,
    selectionMode: Boolean,
    checkedUris: Set<String>,
    onSelect: (VoiceFileItem) -> Unit,
    onToggleCheck: (VoiceFileItem) -> Unit,
    onToggleSelectAll: () -> Unit,
) {
    GlassPanel(
        backdrop = backdrop,
        dark = dark,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (selectionMode) "文件列表（已选 ${checkedUris.size} / ${items.size}）" else "文件列表（${items.size}）",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.weight(1f),
            )
            if (selectionMode) {
                val allChecked = items.filter { it.decodable }.let { it.isNotEmpty() && it.all { f -> f.uriString in checkedUris } }
                Text(
                    text = if (allChecked) "全不选" else "全选",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleSelectAll)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 148.dp)
                .nestedScroll(ListScrollContainment),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(items = items, key = { it.uriString }) { item ->
                val isCurrent = item.uriString == selectedUri
                val isChecked = item.uriString in checkedUris
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            when {
                                selectionMode && isChecked -> MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
                                !selectionMode && isCurrent -> MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
                                dark -> Color(0x14FFFFFF)
                                else -> Color(0xB3FFFFFF)
                            },
                        )
                        .clickable { onSelect(item) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectionMode) {
                        Checkbox(
                            if (isChecked) ToggleableState.On else ToggleableState.Off,
                            { onToggleCheck(item) },
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        Text(
                            text = "时长 ${VoiceMetrics.formatShortDuration(item.durationMs)}",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    StatusBadge(status = item.status)
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: VoiceItemStatus) {
    val isError = status == VoiceItemStatus.Failed || status == VoiceItemStatus.Undecodable
    val isActive = status == VoiceItemStatus.Transcoding || status == VoiceItemStatus.Sent
    val accent = when {
        isError -> MiuixTheme.colorScheme.error
        isActive || status == VoiceItemStatus.Done -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onBackgroundVariant
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = status.label, fontSize = 10.sp, color = accent, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

// ------------------------------------------------------------------------------------
// 波形与播放控制
// ------------------------------------------------------------------------------------

@Composable
private fun WaveformPlayerCard(
    ui: PreviewUiState,
    positionMsFlow: StateFlow<Long>,
    dark: Boolean,
    backdrop: LayerBackdrop,
    onTogglePlay: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onSeekBy: (Long) -> Unit,
    onCancelLoading: () -> Unit,
    onRetry: () -> Unit,
) {
    GlassPanel(backdrop = backdrop, dark = dark, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = ui.selectedName.ifBlank { "未选择文件" },
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))

        val durationMs = ui.durationMs
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(136.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (dark) Color(0x14000000) else Color(0x12000000)),
        ) {
            when {
                ui.phase == PreviewPhase.Loading -> {
                    WaveformSkeleton(modifier = Modifier.fillMaxSize().padding(16.dp))
                }

                ui.phase == PreviewPhase.Error || ui.baseBuckets.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = ui.errorMessage ?: ui.loadStage,
                            fontSize = 12.sp,
                            color = if (ui.phase == PreviewPhase.Error) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onBackgroundVariant,
                            maxLines = 3,
                        )
                    }
                }

                else -> {
                    WaveformCanvas(
                        baseBuckets = ui.baseBuckets,
                        durationMs = durationMs ?: 0L,
                        positionMsFlow = positionMsFlow,
                        resetKey = ui.selectedUri,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        onSeekCommit = onSeekFraction,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when (ui.phase) {
            PreviewPhase.Loading -> {
                LinearProgressIndicator(progress = ui.loadProgress, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = ui.loadStage,
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(text = "取消", onClick = onCancelLoading)
                }
            }

            PreviewPhase.Error -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text("重试", fontSize = 13.sp) }
                    if (ui.unsupportedReason != null) {
                        Text(
                            text = "降级模式：仅展示文件头与帧解析信息，不播放、不送入转码",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (ui.decodable) MiuixTheme.colorScheme.primary
                                else MiuixTheme.colorScheme.disabledSecondaryVariant,
                            )
                            .clickable(enabled = ui.decodable, onClick = onTogglePlay),
                        contentAlignment = Alignment.Center,
                    ) {
                        MiuixSymbol(
                            symbol = if (ui.phase == PreviewPhase.Playing) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play,
                            contentDescription = if (ui.phase == PreviewPhase.Playing) "暂停" else "播放",
                            modifier = Modifier.size(24.dp),
                            tint = MiuixTheme.colorScheme.onPrimary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    // 只有这个时间/提示小组件订阅 positionMs，播放位置跳动不牵连外层 GlassPanel 和整卡
                    PlaybackTimeInfo(
                        positionMsFlow = positionMsFlow,
                        durationMs = durationMs,
                        ui = ui,
                        modifier = Modifier.weight(1f),
                    )
                    if (ui.baseBuckets.isNotEmpty()) {
                        CompactSeekChip(label = "-2s", enabled = ui.decodable, onClick = { onSeekBy(-2_000L) })
                        Spacer(Modifier.width(6.dp))
                        CompactSeekChip(label = "+2s", enabled = ui.decodable, onClick = { onSeekBy(2_000L) })
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackTimeInfo(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long?,
    ui: PreviewUiState,
    modifier: Modifier = Modifier,
) {
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    Column(modifier = modifier) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = VoiceMetrics.formatPlayerTime(positionMs),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = PlaybackRed,
            )
            Text(
                text = VoiceMetrics.formatPlayerTime(durationMs ?: 0L),
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = when {
                    ui.baseBuckets.isEmpty() -> ui.loadStage
                    ui.isLongAudio -> "长音频：流式播放 · 精确跳帧"
                    else -> "点击/拖动波形跳转"
                },
                fontSize = 10.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            val formatLabel = ui.sourceInfo?.formatLabel
            if (!formatLabel.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                // 放在总秒数正下方（右对齐）
                Text(
                    text = formatLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CompactSeekChip(label: String, enabled: Boolean, onClick: () -> Unit) {
    val accent = MiuixTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(accent.copy(alpha = if (enabled) 0.11f else 0.05f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) accent else accent.copy(alpha = 0.4f),
            maxLines = 1,
        )
    }
}

@Composable
private fun WaveformSkeleton(modifier: Modifier = Modifier) {
    val barColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.2f)
    Canvas(modifier = modifier) {
        val bars = 40
        val gap = size.width / bars
        for (i in 0 until bars) {
            val h = (0.2f + 0.6f * kotlin.math.abs(sin(i * 0.7f))) * size.height
            val x = i * gap + gap * 0.25f
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(gap * 0.5f, h),
                cornerRadius = CornerRadius(4f, 4f),
            )
        }
    }
}

@Composable
private fun WaveformCanvas(
    baseBuckets: List<com.emperormummy.silk.preview.WaveBucket>,
    durationMs: Long,
    positionMsFlow: StateFlow<Long>,
    resetKey: String?,
    modifier: Modifier = Modifier,
    onSeekCommit: (Float) -> Unit,
) {
    val restColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.42f)
    val cursorColor = PlaybackRed

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragFraction by remember(resetKey) { mutableStateOf<Float?>(null) }
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    val minHalfHeightPx = with(LocalDensity.current) { 0.6.dp.toPx() }
    // 一整段彩虹 Brush：横跨整个波形宽度从左到右一条完整彩虹，只在画布宽度变化时创建一次
    val rainbowBrush = remember(canvasSize.width) {
        Brush.horizontalGradient(
            colors = WaveformRainbowColors,
            startX = 0f,
            endX = canvasSize.width.toFloat().coerceAtLeast(1f),
        )
    }

    // 只在基础包络或画布尺寸变化时生成一次 Path；播放/拖动过程零重采样、零对象分配
    val barPath = remember(baseBuckets, canvasSize, minHalfHeightPx) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) {
            Path()
        } else {
            buildWaveformPath(baseBuckets, canvasSize.width.toFloat(), canvasSize.height.toFloat(), minHalfHeightPx)
        }
    }

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it },
        ) {
            // positionMs / dragFraction 仅在 draw 阶段读取：位置变化只触发重绘，不触发重组
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val drag = dragFraction
            val progress = when {
                drag != null -> drag
                durationMs > 0L -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
            drawPath(path = barPath, color = restColor)
            val playheadX = (progress.coerceIn(0f, 1f) * w).coerceIn(0f, w)
            if (playheadX > 0.5f) {
                clipRect(left = 0f, top = 0f, right = playheadX, bottom = h) {
                    drawPath(path = barPath, brush = rainbowBrush)
                }
            }
            drawLine(
                color = cursorColor.copy(alpha = 0.85f),
                start = Offset(playheadX, 0f),
                end = Offset(playheadX, h),
                strokeWidth = 2.dp.toPx(),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        dragFraction = null
                        onSeekCommit((offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    // 手势游标用局部普通变量保存，拖动过程不写快照状态，绝不引发重组
                    var lastFraction = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            lastFraction = f
                            dragFraction = f
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val f = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            lastFraction = f
                            dragFraction = f
                        },
                        onDragEnd = {
                            dragFraction = null
                            onSeekCommit(lastFraction)
                        },
                        onDragCancel = { dragFraction = null },
                    )
                },
        )
    }
}

/** 把包络压缩成单条矩形 Path：每帧一次 drawPath + clipRect 即可完成播放区染色。 */
private fun buildWaveformPath(
    baseBuckets: List<com.emperormummy.silk.preview.WaveBucket>,
    widthPx: Float,
    heightPx: Float,
    minHalfHeightPx: Float,
): Path {
    val path = Path()
    if (widthPx <= 0f || heightPx <= 0f) return path
    val targetBuckets = WaveformAnalyzer.bucketCountForWidth(widthPx.toInt())
    val buckets = WaveformAnalyzer.resample(baseBuckets, targetBuckets)
    val centerY = heightPx / 2f
    val stepX = widthPx / targetBuckets
    val barW = (stepX * 0.62f).coerceAtLeast(1f)
    val usableHalf = (centerY - 4f).coerceAtLeast(minHalfHeightPx)
    for (i in 0 until targetBuckets) {
        val b = buckets[i]
        val cx = i * stepX + stepX / 2f
        val rawTop = centerY - b.max * usableHalf
        val rawBottom = centerY - b.min * usableHalf
        val top = rawTop.coerceAtMost(centerY - minHalfHeightPx)
        val bottom = rawBottom.coerceAtLeast(top + minHalfHeightPx * 2f).coerceAtMost(heightPx)
        path.addRect(Rect(left = cx - barW / 2f, top = top, right = cx + barW / 2f, bottom = bottom))
    }
    return path
}

// ------------------------------------------------------------------------------------
// 文件详情（默认折叠 + 二级调试折叠）
// ------------------------------------------------------------------------------------

@Composable
private fun FileDetailsCard(
    ui: PreviewUiState,
    backdrop: LayerBackdrop,
    dark: Boolean,
    uriString: String,
) {
    var expanded by rememberSaveable(ui.selectedUri) { mutableStateOf(true) }
    var debugExpanded by rememberSaveable(ui.selectedUri) { mutableStateOf(false) }
    val context = LocalContext.current

    GlassPanel(
        backdrop = backdrop,
        dark = dark,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "文件详情", fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(
                text = if (expanded) "收起" else "展开",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(4.dp))
            MiuixSymbol(
                symbol = if (expanded) MiuixIcons.Symbol.ExpandLess else MiuixIcons.Symbol.ExpandMore1,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
        }

        if (expanded) {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)

            DetailGroupTitle("一、源文件信息 · 文件属性")
            DetailRow("文件名", ui.selectedName.ifBlank { "未知" })
            DetailRow("文件大小", OutputItem.formatSize(ui.selectedSizeBytes))
            DetailRow("修改时间", formatFullTime(ui.selectedMtime))

            DetailGroupTitle("二、源文件信息 · 编码（压缩容器层）")
            val src = ui.sourceInfo
            DetailRow("格式 / 编码", src?.formatLabel ?: "识别中或未能识别")
            DetailRow(
                "源采样率",
                src?.sourceSampleRateHz?.let { String.format(Locale.ROOT, "%.1f kHz", it / 1000.0) }
                    ?: "未知（SILK 头未声明）",
            )
            DetailRow("源声道数", src?.channels?.let { "$it 声道（单声道）" } ?: "未知")
            val rateText = VoiceMetrics.formatBitrate(ui.bitrateKbps)
            DetailRow(
                "码率",
                if (ui.bitrateIsEstimate) "$rateText（平均估算码率（含容器开销））" else "$rateText（按 AMR 帧类型精确计算）",
            )
            DetailRow(
                "时长",
                if (ui.durationMs != null) {
                    val basis = if (ui.pcmSampleFrames != null) "解码 PCM 帧数/采样率" else "AMR 完整帧数×20ms"
                    "${VoiceMetrics.formatShortDuration(ui.durationMs)}（${ui.durationMs} ms，$basis）"
                } else "未知（解码后按 PCM 帧数计算）",
            )
            DetailRow("PCM 采样帧数", VoiceMetrics.sampleFramesText(ui.pcmSampleFrames))
            if (src != null) {
                DetailRow(
                    if (src.kind == com.emperormummy.silk.preview.VoiceCodecKind.SILK_V3) "SILK 语音包数" else "AMR 帧数",
                    src.frameOrPacketCount.toString() + if (src.truncatedTail) "（末尾有不完整帧已忽略）" else "",
                )
            }

            DetailGroupTitle("三、解码后 PCM 信息")
            DetailRow("源位深", "不适用（压缩语音编码）")
            DetailRow(
                "解码 PCM 位深",
                if (ui.pcmSampleFrames != null) "${PreviewDecoderSpec.PCM_BITS_PER_SAMPLE}-bit little-endian" else "未产出 PCM",
            )
            DetailRow(
                "解码 PCM 采样率 / 声道",
                ui.pcmSampleRate?.let { "${it / 1000} kHz / ${ui.pcmChannels ?: 1} 声道（单声道）" } ?: "未产出",
            )
            DetailRow(
                "是否可解码",
                if (ui.decodable) "是" else "否：${ui.unsupportedReason ?: ui.errorMessage ?: "文件格式不受支持或已损坏"}",
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.onBackground.copy(alpha = 0.05f))
                    .clickable { debugExpanded = !debugExpanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "调试信息", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                MiuixSymbol(
                    symbol = if (debugExpanded) MiuixIcons.Symbol.ExpandLess else MiuixIcons.Symbol.ExpandMore1,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
            if (debugExpanded) {
                Spacer(Modifier.height(4.dp))
                DetailRow("文件头魔数 (Hex)", src?.magicHex ?: "未读取")
                DetailRow("魔数 / 版本 ASCII", src?.let { "${it.magicAscii} / ${it.versionLabel}" } ?: "未知")
                DetailRow("文件头字节数", src?.headerBytes?.let { "$it 字节" } ?: "未知")
                DetailRow("解码器名称", PreviewDecoderSpec.DECODER_NAME)
                DetailRow("解码器版本", PreviewDecoderSpec.DECODER_VERSION)
                DetailRow("缓存状态", ui.cacheStatusText)
                DetailRow("文件 URI / 路径", uriString.ifBlank { "未知" })
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("preview_uri", uriString))
                        Toast.makeText(context, "已复制文件路径/URI", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("复制文件路径", fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun DetailGroupTitle(text: String) {
    Spacer(Modifier.height(10.dp))
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MiuixTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.width(112.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatFullTime(millis: Long): String =
    if (millis <= 0L) "未知（提供方未返回）"
    else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
