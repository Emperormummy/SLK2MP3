package com.emperormummy.silk.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.ui.components.MiuixSymbol
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.NavRow
import com.emperormummy.silk.ui.components.RowDivider
import com.emperormummy.silk.ui.components.SectionLabel
import com.emperormummy.silk.ui.components.SwitchRow
import com.emperormummy.silk.ui.components.glassDialogSurface
import com.emperormummy.silk.ui.navigation.BackAnimationStyle
import com.emperormummy.silk.ui.vm.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBarDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.verticalScrollBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Background
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「设置」一级页：输出目录 + 行为（预测性返回 / 返回动画 / 流光背景）。
 *
 * 输出目录的读写和校验逻辑与改造前完全一致，只是从首页搬到这里；
 * 值通过 [onOutputRootChange] 回传给 [MainScreen]，因为「转换」页也要显示这个路径。
 */
@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun SettingsTab(
    dark: Boolean,
    backdrop: LayerBackdrop,
    inner: PaddingValues,
    scroll: ScrollState,
    outputRoot: java.io.File,
    outputIsCustom: Boolean,
    onOutputRootChange: (root: java.io.File, custom: Boolean) -> Unit,
    onForcePredictiveBackChange: (Boolean) -> Unit,
    settingsViewModel: SettingsViewModel,
) {
    val forcePredictiveBackEnabled by
        settingsViewModel.forcePredictiveBackEnabled.collectAsStateWithLifecycle()
    val backAnimationStyle by settingsViewModel.backAnimationStyle.collectAsStateWithLifecycle()
    val flowBackgroundEnabled by settingsViewModel.flowBackgroundEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 返回动画的二级菜单
    var showBackAnimMenu by remember { mutableStateOf(false) }

    fun applyCustomRoot(treeUri: android.net.Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val dir = SilkStorage.resolveTreePath(treeUri)
        if (dir == null) {
            Toast.makeText(context, "请选择「本机存储」里的文件夹（云盘目录无法直接写入）", Toast.LENGTH_LONG).show()
            return
        }
        if (!SilkStorage.setOutputRoot(context, dir)) {
            Toast.makeText(context, "这个目录不可写，换一个试试", Toast.LENGTH_LONG).show()
            return
        }
        onOutputRootChange(SilkStorage.rootDir, true)
        Toast.makeText(context, "输出目录已改为 ${dir.absolutePath}", Toast.LENGTH_SHORT).show()
    }

    val outputPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri -> if (treeUri != null) applyCustomRoot(treeUri) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(inner)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(26.dp))

        SectionLabel("输出")
        GlassPanel(
            backdrop = backdrop,
            dark = dark,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            NavRow(
                icon = { MiuixSymbol(MiuixIcons.Symbol.Folder, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.primary) },
                title = "输出目录",
                subtitle = outputRoot.absolutePath + if (outputIsCustom) "" else "（默认）",
                onClick = { outputPicker.launch(null) },
            )
            RowDivider()
            NavRow(
                icon = { MiuixSymbol(MiuixIcons.Symbol.Refresh, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.primary) },
                title = "恢复默认目录",
                subtitle = SilkStorage.defaultRootDir.absolutePath,
                onClick = {
                    SilkStorage.setOutputRoot(context, null)
                    onOutputRootChange(SilkStorage.rootDir, false)
                },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "解码产物存入「解码」子文件夹，编码产物存入「编码」子文件夹",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            )
        }

        SectionLabel("行为")
        GlassPanel(
            backdrop = backdrop,
            dark = dark,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            SwitchRow(
                icon = { MiuixSymbol(MiuixIcons.Symbol.Back, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.primary) },
                title = "预测性返回",
                subtitle = "兼容部分系统（如 MagicOS）的手势进度派发缺陷：冷启动首帧后自动重建一次窗口，" +
                    "并接管横竖屏与日夜切换（原地换肤换布局、不重建窗口）以保持手势跟手。" +
                    "关闭则停用兼容处理。应用内横滑与返回键始终可用。",
                checked = forcePredictiveBackEnabled,
                // 由 MainActivity 传入：落盘 → 重建界面的顺序在那边统一处理
                onCheckedChange = onForcePredictiveBackChange,
            )
            RowDivider()
            // 二级菜单入口：只显示当前选择，点开后在弹层里选具体效果
            NavRow(
                icon = { MiuixSymbol(MiuixIcons.Symbol.Layers, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.primary) },
                title = "预测性返回动画",
                subtitle = "${backAnimationStyle.label} · ${backAnimationStyle.description}",
                onClick = { showBackAnimMenu = true },
            )
            RowDivider()
            SwitchRow(
                icon = { MiuixSymbol(MiuixIcons.Symbol.Background, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.primary) },
                title = "动态流光背景",
                subtitle = "Miuix 官方示例的 HyperOS 3 流光：四团柔光缓慢漂移、配色循环渐变。" +
                    "关闭则回到原来的极光渐变。切换立即生效。",
                checked = flowBackgroundEnabled,
                onCheckedChange = { settingsViewModel.setFlowBackgroundEnabled(it) },
            )
        }

        Spacer(Modifier.height(TabBarContentInset))
    }

    /*
     * 二级菜单：返回动画选择。
     *
     * 选项 = Miuix 默认 + ChatGPT 渐隐 + AppShare 5.1.5 里 NavAnimationType 的全部
     * 19 种自定义预测返回效果。列表较高，限制最大高度并内部滚动。
     *
     * 必须写在 GlassScaffold 的 content 里面（[SettingsTab] 的调用点就在 content 里）：
     * miuix 的 OverlayDialog 只是把一个 DialogState 注册到最近的 Scaffold 提供的
     * LocalDialogStates，真正把它画出来的是 Scaffold 内部的 MiuixPopupHost。
     */
    OverlayDialog(
        show = showBackAnimMenu,
        title = "预测性返回动画",
        summary = "共 ${BackAnimationStyle.entries.size} 种，可上下滚动；选中后立即生效。",
        onDismissRequest = { showBackAnimMenu = false },
        // 弹窗本体换成和页面卡片同一种液态玻璃（模糊背景层 + 染色 + 高光描边）
        surface = {
            Modifier.glassDialogSurface(
                backdrop = backdrop,
                dark = dark,
                cornerRadius = cornerRadius,
            )
        },
    ) {
        // 21 项一屏放不下，加一条常驻滚动条：不然用户不知道下面还有内容。
        // isFadeEnabled = false → 不滚动时也可见；内容没溢出时库内部会自动不画。
        // 顺序很关键：verticalScrollBar 必须在 verticalScroll 之前（外层），
        // 否则滚动条会跟着内容一起滚走。
        val menuScroll = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 430.dp)
                .verticalScrollBar(
                    state = menuScroll,
                    // 默认滑块只有 3.64dp 宽、10% 不透明度（几乎看不见）。
                    // 这里换成 onSurface 的 32%，既能提示"下面还有"，又不抢内容。
                    colors = ScrollBarDefaults.scrollBarColors(
                        thumbColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.32f),
                    ),
                    isFadeEnabled = false,
                )
                .verticalScroll(menuScroll),
        ) {
            BackAnimationStyle.entries.forEach { style ->
                val selected = style == backAnimationStyle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            settingsViewModel.setBackAnimationStyle(style)
                            showBackAnimMenu = false
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = style.label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                MiuixTheme.colorScheme.primary
                            } else {
                                MiuixTheme.colorScheme.onBackground
                            },
                        )
                        Text(
                            text = style.description,
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                    if (selected) {
                        MiuixSymbol(
                            symbol = MiuixIcons.Symbol.Ok,
                            contentDescription = "已选中",
                            modifier = Modifier.size(18.dp),
                            tint = MiuixTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
