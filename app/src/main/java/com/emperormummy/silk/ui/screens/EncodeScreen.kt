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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.emperormummy.silk.core.BatchStatus
import com.emperormummy.silk.core.EncodeOptions
import com.emperormummy.silk.core.OutputFormat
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
import com.emperormummy.silk.ui.vm.EncodeViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

import kotlinx.coroutines.launch
/**
 * Silk 编码页：多选音频 → 选参数与输出后缀 → 批量编码。
 * 参数控件用玻璃胶囊代替原生 Spinner，"腾讯格式"用 Miuix Switch。
 */
@Composable
fun EncodeScreen(
    dark: Boolean,
    onBack: () -> Unit,
    viewModel: EncodeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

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
                title = "Silk 编码",
                backdrop = pageBackdrop,
                isContentScrolled = contentScrolled,
                scrollBehavior = scrollBehavior,
                progressiveBlur = true,
                expandable = false,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Back.toImageVector(),
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    if (showBackToTop) {
                        GlassIconButton(
                            onClick = { coroutineScope.launch { scrollState.animateScrollTo(0) } },
                        ) {
                            Icon(
                                // 用向下的箭头倒转 180° 当向上箭头（miuix 符号集里只有 ArrowDown）
                                imageVector = MiuixIcons.Symbol.ArrowDown.toImageVector(),
                                contentDescription = "回到顶部",
                                modifier = Modifier.rotate(180f),
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    GlassIconButton(onClick = { viewModel.refreshOutputs() }) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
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
            // 顶栏高度放到滚动容器里面，内容才会从栏下滑过去
            Spacer(Modifier.height(inner.calculateTopPadding()))
            Spacer(Modifier.height(8.dp))

            FileQueuePanel(
                backdrop = backdrop,
                dark = dark,
                tasks = state.tasks,
                placeholder = "点击选择音频文件（MP3 / WAV / FLAC…）",
                hint = "支持多选，按队列顺序逐个编码",
                onAdd = { picker.launch(arrayOf("audio/*", "application/octet-stream")) },
                onAddFolder = { folderPicker.launch(null) },
                onRemove = viewModel::removeTask,
                onClear = viewModel::clearTasks,
                enabled = state.canEditQueue && !state.scanning,
                scanning = state.scanning,
            )

            Spacer(Modifier.height(14.dp))

            // ---- 参数 ----
            GlassPanel(
                backdrop = backdrop,
                dark = dark,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(18.dp),
            ) {
                Text(
                    text = "输出格式",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(8.dp))
                OptionChips(
                    labels = OutputFormat.ALL.map { "${it.label}" },
                    selectedIndex = OutputFormat.ALL.indexOf(state.options.format).coerceAtLeast(0),
                    onSelect = { viewModel.setFormat(OutputFormat.ALL[it]) },
                    enabled = !state.running,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.options.format.description,
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "采样率",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(8.dp))
                OptionChips(
                    labels = EncodeOptions.SAMPLE_RATES.map { "${it / 1000}k" },
                    selectedIndex = EncodeOptions.SAMPLE_RATES.indexOf(state.options.sampleRate)
                        .coerceAtLeast(0),
                    onSelect = { viewModel.setSampleRate(EncodeOptions.SAMPLE_RATES[it]) },
                    enabled = !state.running,
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "比特率",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(8.dp))
                OptionChips(
                    labels = EncodeOptions.BIT_RATES.map { "${it / 1000}" },
                    selectedIndex = EncodeOptions.BIT_RATES.indexOf(state.options.bitRate)
                        .coerceAtLeast(0),
                    onSelect = { viewModel.setBitRate(EncodeOptions.BIT_RATES[it]) },
                    enabled = !state.running,
                )

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "腾讯格式", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "输出带腾讯文件头的文件，兼容微信/QQ 语音",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                    Switch(
                        checked = state.options.tencent,
                        onCheckedChange = { viewModel.setTencent(it) },
                        enabled = !state.running,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ---- 主操作 ----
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
                        TextButton(text = "取消", onClick = { viewModel.cancelEncode() })
                    }
                } else {
                    // 主操作：动态流光底（和页面背景同一套 AGSL 着色器）
                    FlowLightButton(
                        text = when {
                            state.tasks.isEmpty() -> "请先选择文件"
                            state.pendingCount == 0 -> "队列都已转换完成"
                            state.pendingCount > 1 -> "开始编码（${state.pendingCount} 个文件）"
                            state.tasks.any { it.status == BatchStatus.Success } -> "继续编码剩余 1 个"
                            else -> "开始编码"
                        },
                        onClick = { viewModel.startEncode() },
                        dark = dark,
                        enabled = state.canStart,
                        // 选过文件后加一圈彩虹描边：不用读文案也知道主操作已经可用
                        rainbowBorder = state.tasks.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "编码同样在本机完成，输出为 ${state.options.format.label} · ${SilkStorage.encodeDir.absolutePath}",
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
            SectionLabel("编码结果（${state.outputs.size}）")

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

        OverlayDialog(
            show = detailItem != null,
            title = detailItem?.name ?: "",
            summary = detailItem?.path ?: "",
            onDismissRequest = { detailItem = null },
        ) {
            Column {
                Text(
                    text = detailItem?.let { it.sizeText } ?: "",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            detailItem?.let { item ->
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("path", item.path))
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
