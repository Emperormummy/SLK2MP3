package com.emperormummy.silk.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.emperormummy.silk.core.AudioOutputFormat
import com.emperormummy.silk.core.BatchStatus
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.ui.components.MiuixSymbol
import com.emperormummy.silk.ui.components.FileQueuePanel
import com.emperormummy.silk.ui.components.FlowLightButton
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.GlassScaffold
import com.emperormummy.silk.ui.components.OptionChips
import com.emperormummy.silk.ui.components.OutputRow
import com.emperormummy.silk.ui.components.openOutputWith
import com.emperormummy.silk.ui.components.shareOutput
import com.emperormummy.silk.ui.components.SectionLabel
import com.emperormummy.silk.ui.components.StatusBanner
import com.emperormummy.silk.ui.components.overScrollVertical
import com.emperormummy.silk.ui.vm.DecodeViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

import kotlinx.coroutines.launch
/**
 * Silk 解码页：多选文件 → 排队解码 → 展示结果列表。
 *
 * UI 侧只做三件事：把事件转给 [DecodeViewModel]、渲染它给出的状态、开系统文件选择器。
 */
@Composable
fun DecodeScreen(
    dark: Boolean,
    onBack: () -> Unit,
    /** 「跳回预览」入口：携带点击项的 URI 字符串跳回 Silk预览 并定位 */
    onOpenPreview: (String) -> Unit = {},
    viewModel: DecodeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // OpenMultipleDocuments：一次可选多个文件，且支持持久化读权限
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
            viewModel.addFiles(uris)
        }
    }

    // 选择整个文件夹：递归把里面所有可识别文件加入队列
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.addTree(treeUri)
        }
    }

    var detailItem by remember { mutableStateOf<OutputItem?>(null) }
    var deleteTarget by remember { mutableStateOf<OutputItem?>(null) }

    // 顶栏折叠/模糊的驱动：nestedScroll 提供滚动量，overScrollVertical 补上顶部回弹
    val scrollBehavior = MiuixScrollBehavior()
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    // 输入/输出很多把页面撑得很长时，只要向下翻过一屏多点，顶栏就自动出现「回到顶部」
    // 按钮；用 derivedStateOf 只在跨过阈值时重组一次顶栏，不会每滚一像素重组。
    val backToTopThresholdPx = with(LocalDensity.current) { 280.dp.toPx() }
    val showBackToTop by remember(backToTopThresholdPx) {
        derivedStateOf { scrollState.value > backToTopThresholdPx }
    }
    // 只在真正越过几像素时翻转，避免每滚一像素重组一次顶栏。
    // 顶部回弹也算"内容压到栏下"（Mishka 的 `isContentScrolled` 同样把 overscroll 计进去）
    val contentScrolled by remember {
        derivedStateOf { scrollState.value > 2 || scrollBehavior.state.overscrollOffset < -1f }
    }

    GlassScaffold(
        dark = dark,
        topBar = { pageBackdrop ->
            // 官方示例（example/shared/.../GlassPage.kt、docs/demo/GlassTopAppBarDemo.kt）的写法：
            // GlassTopAppBar 直接对着**页面层**（流光背景 + 从栏下滑过的内容）做渐进模糊。
            // progressiveBlur = true 时按钮采样的是"已经糊好的栏后场景"；关掉它会退回
            // actionBarMask（一块不透明遮罩），夜间一滚动按钮就是纯黑。
            GlassTopAppBar(
                title = "Silk 解码",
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
                    if (showBackToTop) {
                        GlassIconButton(
                            onClick = { coroutineScope.launch { scrollState.animateScrollTo(0) } },
                            // actions 容器是零间距 Row，给右侧留 8dp 间距，让按钮整体左移、不贴合刷新按钮
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            // 普通线性箭头：Back（左向线箭头）顺时针转 90° 变向上，默认 Demibold 字重与其他图标一致
                            MiuixSymbol(
                                symbol = MiuixIcons.Symbol.Back,
                                contentDescription = "回到顶部",
                                modifier = Modifier.size(24.dp).rotate(90f),
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    GlassIconButton(onClick = { viewModel.refreshOutputs() }) {
                        MiuixSymbol(
                            symbol = MiuixIcons.Symbol.Refresh,
                            contentDescription = "刷新",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { backdrop, inner ->
        val layoutDirection = LocalLayoutDirection.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 官方顺序：scrollEndHaptic → overScrollVertical（把回弹写回 state）
                // → nestedScroll（顶栏折叠/浮起） → 滚动容器
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(scrollState)
                .padding(
                    start = inner.calculateStartPadding(layoutDirection) + 16.dp,
                    end = inner.calculateEndPadding(layoutDirection) + 16.dp,
                ),
        ) {
            // 顶栏高度放到滚动容器**里面**：内容才能从栏下滑过去，模糊带才有东西可糊
            Spacer(Modifier.height(inner.calculateTopPadding()))
            Spacer(Modifier.height(8.dp))

            state.handoffNotice?.let { notice ->
                StatusBanner(
                    message = notice,
                    isError = false,
                    dark = dark,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
            }

            FileQueuePanel(
                backdrop = backdrop,
                dark = dark,
                tasks = state.tasks,
                placeholder = "点击选择 .slk / .silk / .amr 文件",
                hint = "AMR 与 Silk 内容相同，只是扩展名不同，都可直接解码；未转码项可点「预览」跳回语音预览",
                onAdd = { picker.launch(arrayOf("*/*")) },
                onAddFolder = { folderPicker.launch(null) },
                onRemove = viewModel::removeTask,
                onClear = viewModel::clearTasks,
                enabled = state.canEditQueue && !state.scanning,
                scanning = state.scanning,
                onPreviewTask = { task -> onOpenPreview(task.file.uri.toString()) },
            )

            Spacer(Modifier.height(14.dp))

            // 主操作 / 进度卡片
            GlassPanel(
                backdrop = backdrop,
                dark = dark,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(18.dp),
            ) {
                if (state.running) {
                    val total = state.batchTotal.takeIf { it > 0 } ?: state.tasks.size
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = state.stage?.label ?: "处理中",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (total > 1) {
                            Text(
                                text = "${state.currentIndex.coerceAtLeast(1)} / $total",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = state.overall ?: state.progress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = state.progress?.let { "当前文件 ${(it * 100).toInt()}%" } ?: "请稍候…",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                        TextButton(text = "取消", onClick = { viewModel.cancelDecode() })
                    }
                } else {
                    // 产物格式：WAV = 无损原样，MP3 = LAME 最高码率
                    Text(
                        text = "输出格式",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OptionChips(
                        labels = AudioOutputFormat.ALL.map { it.label },
                        selectedIndex = AudioOutputFormat.ALL.indexOf(state.format).coerceAtLeast(0),
                        onSelect = { index -> viewModel.setFormat(AudioOutputFormat.ALL[index]) },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = state.format.description,
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                    Spacer(Modifier.height(16.dp))

                    // 主操作：动态流光底（和页面背景同一套 AGSL 着色器）
                    FlowLightButton(
                        text = when {
                            state.tasks.isEmpty() -> "请先选择文件"
                            state.pendingCount == 0 -> "队列都已转换完成"
                            state.pendingCount > 1 -> "开始解码（${state.pendingCount} 个文件）"
                            state.tasks.any { it.status == BatchStatus.Success } -> "继续解码剩余 1 个"
                            else -> "开始解码"
                        },
                        onClick = { viewModel.startDecode() },
                        dark = dark,
                        enabled = state.canStart,
                        // 选过文件后加一圈彩虹描边：不用读文案也知道主操作已经可用
                        rainbowBorder = state.tasks.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "解码在本机完成，不联网、不上传；输出到 ${SilkStorage.decodeDir.absolutePath}",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }

            state.message?.let { message ->
                Spacer(Modifier.height(12.dp))
                StatusBanner(message = message, isError = state.isError, dark = dark)
            }

            Spacer(Modifier.height(4.dp))
            SectionLabel("解码结果（${state.outputs.size}）")

            if (state.outputs.isEmpty()) {
                GlassPanel(
                    backdrop = backdrop,
                    dark = dark,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.loadingOutputs) "正在读取输出目录…" else "输出目录还是空的",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.outputs.forEach { item ->
                        OutputRow(
                            item = item,
                            dark = dark,
                            // 点整行 = 选应用打开；右侧按钮 = 分享；长按 = 详情（复制路径/删除）
                            onClick = { openOutputWith(context, item) },
                            onShare = { shareOutput(context, item) },
                            onLongClick = { detailItem = item },
                        )
                    }
                }
            }

            Spacer(Modifier.height(inner.calculateBottomPadding() + 36.dp))
        }

        // ---- 详情弹窗 ----
        OverlayDialog(
            show = detailItem != null,
            title = detailItem?.name ?: "",
            summary = detailItem?.path ?: "",
            onDismissRequest = { detailItem = null },
        ) {
            Column {
                Text(
                    text = detailItem?.let { "${it.sizeText} · ${formatDate(it.lastModified)}" } ?: "",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            detailItem?.let { item ->
                                val clipboard =
                                    context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText("path", item.path),
                                )
                            }
                            detailItem = null
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("复制路径", fontSize = 14.sp) }
                    TextButton(
                        text = "删除",
                        onClick = {
                            deleteTarget = detailItem
                            detailItem = null
                        },
                    )
                }
            }
        }

        // ---- 删除确认 ----
        OverlayDialog(
            show = deleteTarget != null,
            title = "删除文件",
            summary = "将从输出目录永久删除 ${deleteTarget?.name ?: ""}，此操作不可撤销。",
            onDismissRequest = { deleteTarget = null },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(text = "取消", onClick = { deleteTarget = null }, modifier = Modifier.weight(1f))
                Button(
                    onClick = {
                        deleteTarget?.let { viewModel.deleteOutput(it) }
                        deleteTarget = null
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("删除", fontSize = 14.sp) }
            }
        }
    }
}

private fun formatDate(millis: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(millis))
