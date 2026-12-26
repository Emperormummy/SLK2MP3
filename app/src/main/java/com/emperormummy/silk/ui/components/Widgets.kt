package com.emperormummy.silk.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.emperormummy.silk.core.BatchStatus
import com.emperormummy.silk.core.BatchTask
import com.emperormummy.silk.core.OutputItem
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.ExpandLess
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore1
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 分组小标题（Miuix SmallTitle 的语义包装）。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    SmallTitle(text = text, modifier = modifier)
}

/**
 * 状态反馈条：成功/失败/进行中的统一呈现。
 * 用半透明底色，避免在极光背景上出现"贴纸感"的纯色块。
 */
@Composable
fun StatusBanner(
    message: String,
    isError: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary
    val textColor = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onBackground
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bannerColor(isError, dark), RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(accent, RoundedCornerShape(50)),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = message,
            color = textColor,
            fontSize = 13.sp,
            maxLines = 4,
        )
    }
}

/** 一个产物条目：文件名 + 体积/时间。 */
@Composable
fun OutputRow(
    item: OutputItem,
    dark: Boolean,
    modifier: Modifier = Modifier,
    /** 点击整行：弹出"用什么打开"的应用选择器 */
    onClick: () -> Unit,
    /** 点击右侧按钮：调起系统分享面板；为空时不显示按钮 */
    onShare: (() -> Unit)? = null,
    /** 长按整行：查看详情（复制路径 / 删除），避免这些操作被"打开方式"挤掉 */
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bannerColor(isError = false, dark = dark))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.size(4.dp))
            Text(
                text = "${item.sizeText} · ${formatTime(item.lastModified)}",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        if (onShare != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                    .clickable { onShare.invoke() },
                contentAlignment = Alignment.Center,
            ) {
                MiuixSymbol(
                    symbol = MiuixIcons.Symbol.Share,
                    contentDescription = "分享 ${item.name}",
                    modifier = Modifier.size(17.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * 胶囊选择器（采样率 / 比特率）。
 * 用玻璃胶囊代替 Spinner，视觉上更贴近 HyperOS 的"液态"控件。
 */
@Composable
fun OptionChips(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            // 运行中禁选时整体压暗，明确传达"本批参数已锁定"
            .alpha(if (enabled) 1f else 0.45f),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val container = if (selected) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onBackground.copy(alpha = 0.06f)
            }
            val contentColor = if (selected) {
                MiuixTheme.colorScheme.onPrimary
            } else {
                MiuixTheme.colorScheme.onBackground
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    // 必须先 clip 再 clickable：background 的圆角只影响填充形状，
                    // 不会裁剪 clickable 的水波纹；不裁剪时按下会露出一块矩形灰底。
                    .clip(RoundedCornerShape(50))
                    .background(container)
                    .clickable(enabled = enabled) { onSelect(index) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    color = contentColor,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 批量文件队列面板：空态是一个"投放区"，有文件时逐条展示名称、体积与转换状态。
 * 解码页与编码页共用，保证两个流程的手感一致。
 */
/**
 * 队列展开 / 收起的弹簧，参数照抄 miuix 自己弹窗进场用的那一套
 * （`MiuixPopupUtils.rememberDefaultDialogEnterTransition` 里的
 * `spring(dampingRatio = 0.88f, stiffness = 450f)`），
 * 所以手感跟系统里其它弹层一致，不会显得"硬切"。
 *
 * 尺寸与透明度是两个不同的泛型，各留一份。
 */
private val QueueSizeSpec: SpringSpec<IntSize> = spring(dampingRatio = 0.88f, stiffness = 450f)
private val QueueAlphaSpec: SpringSpec<Float> = spring(dampingRatio = 0.88f, stiffness = 450f)

@Composable
fun FileQueuePanel(
    backdrop: LayerBackdrop,
    dark: Boolean,
    tasks: List<BatchTask>,
    placeholder: String,
    onAdd: () -> Unit,
    onRemove: (Long) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hint: String? = null,
    /** 递归读取整个文件夹；为空时不显示入口 */
    onAddFolder: (() -> Unit)? = null,
    /** 正在扫描文件夹 */
    scanning: Boolean = false,
    /** 非空时，对未在转码的 SLK/AMR 队列项显示「预览」入口（跳回语音预览页并定位）；编码页不传则隐藏 */
    onPreviewTask: ((BatchTask) -> Unit)? = null,
) {
    // 队列折叠：文件一多，整列铺开会把「开始解码」挤到屏幕外，所以默认只露第一条
    var expanded by remember { mutableStateOf(false) }
    val collapsible = tasks.size > 1

    GlassPanel(modifier = modifier.fillMaxWidth(), backdrop = backdrop, dark = dark) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    scanning -> "正在扫描文件夹…"
                    tasks.isEmpty() -> "输入文件"
                    else -> {
                        // 折叠时只露第一条，正在处理的那条未必在可见范围内，
                        // 所以把"第几项 / 百分之几"放到标题上，收起状态也能看到进度
                        val runningIndex = tasks.indexOfFirst { it.status == BatchStatus.Running }
                        if (runningIndex >= 0) {
                            val percent = tasks[runningIndex].progress
                                ?.let { " · ${(it * 100).toInt()}%" } ?: ""
                            "输入文件（${tasks.size}）· 第 ${runningIndex + 1} 项$percent"
                        } else {
                            "输入文件（${tasks.size}）"
                        }
                    }
                },
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.weight(1f),
            )
            if (tasks.isNotEmpty()) {
                // 三个操作只留图标（主色蓝），不再带文字：标题行本来就不宽，
                // 文字按钮会把「输入文件（N）」挤没。图标沿用 Miuix 自带符号：
                // 文件夹 / 加号 / 垃圾桶（清空）。
                if (onAddFolder != null) {
                    QueueActionButton(
                        symbol = MiuixIcons.Symbol.Folder,
                        contentDescription = "选择文件夹",
                        enabled = enabled,
                        onClick = onAddFolder,
                    )
                }
                QueueActionButton(
                    symbol = MiuixIcons.Symbol.Add,
                    contentDescription = "添加文件",
                    enabled = enabled,
                    onClick = onAdd,
                )
                QueueActionButton(
                    symbol = MiuixIcons.Symbol.Delete,
                    contentDescription = "清空列表",
                    enabled = enabled,
                    onClick = onClear,
                )
            }
        }
        Spacer(Modifier.size(10.dp))

        if (tasks.isEmpty()) {
            AddFilesBox(
                placeholder = placeholder,
                enabled = enabled,
                onAdd = onAdd,
            )
            if (onAddFolder != null) {
                Spacer(Modifier.size(10.dp))
                // 注意：miuix Button 的【默认】配色是 secondaryVariant（surfaceContainerHigh，
                // 也就是灰色）。要主题蓝必须显式传 buttonColorsPrimary()，它用的是 colorScheme.primary
                // （浅色 #3482FF / 深色 #277AF7）。
                Button(
                    onClick = onAddFolder,
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "选择整个文件夹（含子目录）",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        } else {
            Column {
                // 展开/收起入口放在最上面：折叠时是"点击展开其余 N 项"，
                // 展开后同一位置变成"收起文件列表"，手指不用在长列表里来回找
                if (collapsible) {
                    QueueToggleBar(
                        expanded = expanded,
                        remaining = tasks.size - 1,
                        onToggle = { expanded = !expanded },
                    )
                    Spacer(Modifier.size(8.dp))
                }

                // 第一条常驻、永远不动；展开时只让"它下面"长出来。
                // 这样动画是一段高度伸缩，而不是整块重排（重排会跳一下，看着很硬）
                QueueRow(
                    index = 1,
                    task = tasks.first(),
                    dark = dark,
                    removable = enabled,
                    onRemove = { onRemove(tasks.first().id) },
                    onPreview = if (onPreviewTask != null && tasks.first().status != BatchStatus.Running) {
                        { onPreviewTask(tasks.first()) }
                    } else null,
                )

                if (collapsible) {
                    // 折叠时在最后一条下面补两道细边，视觉上像还压着一叠文件。
                    // 纯装饰，点击区域在上面的 QueueToggleBar
                    AnimatedVisibility(
                        visible = !expanded,
                        enter = fadeIn(animationSpec = tween(durationMillis = 160)),
                        exit = fadeOut(animationSpec = tween(durationMillis = 100)),
                    ) {
                        StackedFileEdges(modifier = Modifier.padding(top = 6.dp))
                    }

                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandVertically(
                            animationSpec = QueueSizeSpec,
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = QueueAlphaSpec),
                        exit = shrinkVertically(
                            animationSpec = QueueSizeSpec,
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = tween(durationMillis = 120)),
                    ) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 从第二条开始；前面的 Column 不再用 spacedBy，
                            // 否则 0 高度的 AnimatedVisibility 也会占掉一段间距
                            tasks.drop(1).forEachIndexed { offset, task ->
                                QueueRow(
                                    index = offset + 2,
                                    task = task,
                                    dark = dark,
                                    removable = enabled,
                                    onRemove = { onRemove(task.id) },
                                    onPreview = if (onPreviewTask != null && task.status != BatchStatus.Running) {
                                        { onPreviewTask(task) }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }
        }

        hint?.let {
            Spacer(Modifier.size(8.dp))
            Text(
                text = it,
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.75f),
            )
        }
    }
}

/**
 * 队列标题行的小按钮：只有图标、主色蓝，没有文字。
 *
 * 触控尺寸 32dp × 32dp，图标 18dp；禁用时用主色 38% 透明度（和 miuix 禁用文字一致）。
 * 顺序与其它可点元素一样：先 clip 再 clickable，水波纹才不会溢出成方角。
 */
@Composable
private fun QueueActionButton(
    symbol: VariableSymbol,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        MiuixSymbol(
            symbol = symbol,
            contentDescription = contentDescription,
            modifier = Modifier.size(18.dp),
            tint = if (enabled) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.primary.copy(alpha = 0.38f)
            },
        )
    }
}

/**
 * 「选择音频文件」入口：miuix 蓝框（主色描边 + 圆角），点一下开系统文件选择器。
 *
 * 只加描边不改填充，玻璃面板的模糊背景能透出来，和 miuix 的 Outlined 观感一致。
 */
@Composable
private fun AddFilesBox(
    placeholder: String,
    enabled: Boolean,
    onAdd: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val accent = MiuixTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(width = 1.5.dp, color = accent.copy(alpha = 0.85f), shape = shape)
            .clickable(enabled = enabled, onClick = onAdd)
            .padding(vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MiuixSymbol(
                symbol = MiuixIcons.Symbol.Folder,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(28.dp),
            )
            Spacer(Modifier.size(8.dp))
            Text(text = placeholder, fontSize = 13.sp)
            Spacer(Modifier.size(4.dp))
            Text(
                text = "可以一次选多个文件，会按顺序自动排队",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/**
 * 队列折叠开关：放在列表**最上面**，折叠/展开两个状态都占同一个位置。
 *
 * 用主色（蓝）文字 + 10% 主色底，一眼能看出是可点的；整行都是点击区域。
 */
@Composable
private fun QueueToggleBar(
    expanded: Boolean,
    remaining: Int,
    onToggle: () -> Unit,
) {
    val accent = MiuixTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 顺序关键：clip 必须在 clickable 之前，否则按压水波纹是矩形（同 OptionChips 的坑）
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.10f))
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (expanded) "收起文件列表" else "点击展开其余 $remaining 项",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = accent,
        )
        MiuixSymbol(
            symbol = if (expanded) MiuixIcons.Symbol.ExpandLess else MiuixIcons.Symbol.ExpandMore1,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 折叠态的"文件堆叠"装饰：两道逐级收窄的细边，像下面还压着一叠文件。
 * 不响应点击（点击统一交给上面的 [QueueToggleBar]）。
 */
@Composable
private fun StackedFileEdges(modifier: Modifier = Modifier) {
    val edge = MiuixTheme.colorScheme.onBackgroundVariant
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .height(6.dp)
                .background(edge.copy(alpha = 0.14f), RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.size(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .height(6.dp)
                .background(edge.copy(alpha = 0.08f), RoundedCornerShape(4.dp)),
        )
    }
}

/**
 * 动态流光按钮：把背景那套 AGSL 流光铺进按钮，作为主操作（开始解码 / 开始编码）。
 * 选完文件后（[rainbowBorder] = true）外面再套一圈旋转的彩虹渐变描边。
 *
 * 为什么不用 miuix `Button`：`Button` 只接受纯色 `ButtonColors`，刷不了 Shader。
 * 所以这里自己画：clip → 流光 → clickable → 文字；尺寸与 miuix Button 对齐
 * （`MinHeight` 40dp、圆角 `CornerRadius` 16dp），外观上仍是一只 miuix 形状的按钮。
 *
 * - 禁用态**不挂**着色器（连 30fps 时钟都不跑），回落到 miuix 的禁用灰；
 * - 文字颜色随主题走：深色主题流光偏深 → 浅色字；浅色主题是粉彩 → 深色字，
 *   两种主题下对比度都够。
 *
 * 着色器不可用时 [flowLightSurface] 内部会回落到静态极光渐变，按钮不会变空白。
 */
@Composable
fun FlowLightButton(
    text: String,
    onClick: () -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** 选完文件后给主操作加一圈彩虹渐变描边（提示"现在可以点了"） */
    rainbowBorder: Boolean = false,
) {
    val shape = RoundedCornerShape(ButtonDefaults.CornerRadius)
    val contentColor = if (dark) Color(0xFFF5F8FF) else Color(0xFF10131A)
    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (enabled) {
                    Modifier.flowLightSurface(
                        dark = dark,
                        highlightBorder = rainbowBorder,
                        borderCornerRadius = ButtonDefaults.CornerRadius,
                    )
                } else {
                    Modifier.background(MiuixTheme.colorScheme.disabledSecondaryVariant)
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = ButtonDefaults.MinHeight)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) {
                contentColor
            } else {
                MiuixTheme.colorScheme.disabledOnSecondaryVariant
            },
        )
    }
}

private const val STATUS_PENDING = 0
private const val STATUS_RUNNING = 1
private const val STATUS_DONE = 2
private const val STATUS_FAILED = 3

@Composable
private fun QueueRow(
    index: Int,
    task: BatchTask,
    dark: Boolean,
    removable: Boolean,
    onRemove: () -> Unit,
    onPreview: (() -> Unit)? = null,
) {
    val statusKind = when (task.status) {
        BatchStatus.Pending -> STATUS_PENDING
        BatchStatus.Running -> STATUS_RUNNING
        BatchStatus.Success -> STATUS_DONE
        BatchStatus.Failed -> STATUS_FAILED
    }
    val accent = when (statusKind) {
        // 序号（以及完成/失败标记）统一用主色蓝，失败仍用错误色
        STATUS_FAILED -> MiuixTheme.colorScheme.error
        else -> MiuixTheme.colorScheme.primary
    }
    val secondary = when (statusKind) {
        STATUS_FAILED -> MiuixTheme.colorScheme.error
        else -> MiuixTheme.colorScheme.onBackgroundVariant
    }

    // 文件大小单独用主色蓝：AnnotatedString 里给"大小"这一段染色，
    // 其余状态文字仍走 secondary（灰），一行里两种颜色也能正常换行
    val sizeColor = MiuixTheme.colorScheme.primary
    val statusText: AnnotatedString = when (task.status) {
        BatchStatus.Pending -> buildAnnotatedString {
            withStyle(SpanStyle(color = sizeColor)) { append(task.file.sizeText) }
        }

        BatchStatus.Running -> AnnotatedString(
            buildString {
                append(task.stage ?: "准备中")
                task.progress?.let { append(" · ${(it * 100).toInt()}%") }
            },
        )

        BatchStatus.Success -> buildAnnotatedString {
            append("完成 · ")
            withStyle(SpanStyle(color = sizeColor)) {
                append(task.output?.sizeText ?: task.file.sizeText)
            }
        }

        BatchStatus.Failed -> AnnotatedString("失败 · ${task.message ?: "未知原因"}")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bannerColor(isError = false, dark = dark))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(accent.copy(alpha = if (statusKind == STATUS_PENDING) 0.10f else 0.18f), RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when (statusKind) {
                    STATUS_DONE -> "✓"
                    STATUS_FAILED -> "!"
                    else -> index.toString()
                },
                fontSize = 11.sp,
                color = accent,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = task.file.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.size(2.dp))
            Text(
                text = statusText,
                fontSize = 11.sp,
                color = secondary,
                maxLines = 2,
            )
        }

        if (onPreview != null) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                    .clickable(onClick = onPreview)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "预览",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (removable) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                MiuixSymbol(
                    symbol = MiuixIcons.Symbol.Delete,
                    contentDescription = "移除",
                    modifier = Modifier.size(15.dp),
                    tint = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}

private fun bannerColor(isError: Boolean, dark: Boolean): Color = when {
    isError -> if (dark) Color(0x33FF453A) else Color(0x1AFF453A)
    dark -> Color(0x1AFFFFFF)
    else -> Color(0xB3FFFFFF)
}

fun formatTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
