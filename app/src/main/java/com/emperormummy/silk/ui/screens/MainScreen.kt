package com.emperormummy.silk.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.ui.components.GlassScaffold
import com.emperormummy.silk.ui.vm.SettingsViewModel
import com.emperormummy.silk.ui.components.IosLiquidGlassNavigationBar
import com.emperormummy.silk.ui.components.IosTabItem
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ConvertFile
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Settings

/**
 * 应用主界面的三个一级页。
 *
 * 只有这三个是「平级」的（底部悬浮底栏切换）；解码页 / 编码页 / 开源许可页仍然是
 * 压在栈上的二级页，进去之后底栏跟着一级页一起退场。
 */
enum class MainTab(val label: String) {
    Convert("转换"),
    Settings("设置"),
    About("关于"),
}

/**
 * 底栏胶囊的宽度。
 *
 * 组件本身会 `fillMaxWidth`，不夹一下就是"通屏一条"，看着像页签栏而不是悬浮胶囊。
 * 236dp ≈ 3 × 72dp 项 + 间距 + 内边距，在 360dp 宽的手机上正好是"小小一块居中"。
 */
private val TabBarWidth = 236.dp

/**
 * 底栏占位：每个一级页的滚动内容末尾都要空出这么多。
 *
 * miuix 的 `Scaffold.floatingToolbar` 是**浮**在内容上的，不参与 content padding，
 * 不预留就会把最后一项压住。数值 = 胶囊高 62 + 离屏幕底 32 + 与内容的一点呼吸空间。
 */
internal val TabBarContentInset = 104.dp

/**
 * 底栏离屏幕底边的距离（含系统手势条），和 Mishka 一致。
 *
 * Miuix 的 `Scaffold.floatingToolbar` 只留 `FloatingToolbarSpacing = 4dp` +
 * `navigationBars` 内边距。多数机器手势条的 `navigationBars` 是 24dp → 合计 28dp，
 * 看着就比 Mishka 低一截；而部分 ROM（以及三键导航之外的沉浸式机型）会把这个内边距
 * 报成 0，底栏就直接贴到屏幕底了。这里按"离底 32dp"反算要补多少，
 * 两种情况都落在同一个高度上。
 */
private val TabBarBottomGap = 32.dp

/** Miuix `Scaffold` 自己已经给的间距（源码里的 `FloatingToolbarSpacing`）。 */
private val ScaffoldToolbarSpacing = 4.dp

/**
 * 主界面：一个 [GlassScaffold]（**一层**流光背景 + 一层 Scaffold）+ 三个一级页 + 悬浮底栏。
 *
 * 三个一级页共用同一个 Scaffold/背景，所以切换 Tab 时只有内容在动，流光背景完全连续；
 * 解码页 / 编码页是另外的 entry，各自带一层背景，push 进来时整页盖住。
 *
 * 底栏直接用 miuix-glass 自带的 [GlassNavigationBar]（iOS Liquid Glass）：
 * - 材质是 `GlassMaterials.puredThinGlass` + 玻璃着色器，真实采样背后的流光做模糊/折射；
 * - 选中指示块是一块会滑动的胶囊，**按住底栏左右拖**时跟着手指走，松手才吸附并切换；
 * - 组件自己处理按压、无障碍、大字号和横竖屏，不用我们手写手势。
 *
 * @param tab 当前选中项（状态在 [com.emperormummy.silk.MainActivity] 里，可随进程重建恢复）
 * @param onTabChange 切换回调
 * @param onForcePredictiveBackChange 「强制启用预测性返回回调」开关的回调，
 *   落盘 / 写系统标志 / 重建界面的顺序由 MainActivity 统一处理
 */
@Composable
fun MainScreen(
    dark: Boolean,
    tab: MainTab,
    onTabChange: (MainTab) -> Unit,
    onOpenDecoder: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenEncoder: () -> Unit,
    onOpenLicense: () -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenIssues: () -> Unit,
    onOpenAuthor: () -> Unit,
    onForcePredictiveBackChange: (Boolean) -> Unit,
    settingsViewModel: SettingsViewModel,
) {
    // 三个 Tab 各记各的滚动位置：AnimatedContent 会把离开的那个 dispose 掉，
    // 状态留在这里才不会被重置（`rememberScrollState` 内部是 rememberSaveable）
    val convertScroll = rememberScrollState()
    val settingsScroll = rememberScrollState()
    val aboutScroll = rememberScrollState()

    // 输出目录是「转换」（显示在哪）和「设置」（在哪改）共用的，状态提到这一层
    var outputRoot by remember { mutableStateOf(SilkStorage.rootDir) }
    var outputIsCustom by remember { mutableStateOf(SilkStorage.isCustomRoot) }

    // 顺序必须和 [MainTab] 一致：selectedIndex 用的就是 ordinal。
    // 列表要稳定（GlassNavigationItem 里有 badge/CompositionLocal 的生命周期）
    val barItems = remember {
        listOf(
            IosTabItem(icon = MiuixIcons.Symbol.ConvertFile, label = MainTab.Convert.label),
            IosTabItem(icon = MiuixIcons.Symbol.Settings, label = MainTab.Settings.label),
            IosTabItem(icon = MiuixIcons.Symbol.Info, label = MainTab.About.label),
        )
    }

    GlassScaffold(
        dark = dark,
        floatingToolbar = { backdrop ->
            // Miuix 只留 4dp + 导航栏内边距，这里补到"离屏幕底 32dp"：
            // 手势条内边距为 0 的 ROM 上底栏也不会贴着屏幕底边。
            val navInset = WindowInsets.navigationBars
                .asPaddingValues()
                .calculateBottomPadding()
            val extraGap = (TabBarBottomGap - ScaffoldToolbarSpacing - navInset)
                .coerceAtLeast(0.dp)

            // iOS 液态玻璃底栏：折射 + 会滑动的玻璃珠子（见 IosLiquidGlassNavigationBar.kt）
            IosLiquidGlassNavigationBar(
                items = barItems,
                selectedIndex = tab.ordinal,
                onItemClick = { index -> onTabChange(MainTab.entries[index]) },
                // `GlassScaffold` 传下来的就是「流光背景 + 页面内容」的页面层，
                // 内容滑到底栏底下时会被真实折射进去
                backdrop = backdrop,
                isBlurActive = true,
                isDark = dark,
                showLabels = true,
                modifier = Modifier.padding(bottom = extraGap),
            )
        },
    ) { backdrop, inner ->
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                // 往右边（设置/关于）滑入、往左回来，方向跟手指预期一致；
                // 位移只有屏宽的 1/14，够表达层级又不至于晃眼
                val forward = targetState.ordinal > initialState.ordinal
                val offset: (Int) -> Int = { width -> if (forward) width / 14 else -width / 14 }
                // 旧的先淡出（120ms），新的稍晚一点再进：重叠只有 60ms，
                // 不会出现两页文字长时间同屏的重影
                (fadeIn(tween(200, delayMillis = 60)) +
                    slideInHorizontally(tween(240, delayMillis = 60), offset))
                    .togetherWith(fadeOut(tween(120)))
                    // 三个页面都是整屏，尺寸不会变；不裁切，避免切换瞬间被切边
                    .using(SizeTransform(clip = false))
            },
            label = "main-tab",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            when (current) {
                MainTab.Convert -> ConvertTab(
                    dark = dark,
                    backdrop = backdrop,
                    inner = inner,
                    scroll = convertScroll,
                    outputRoot = outputRoot.absolutePath,
                    onOpenDecoder = onOpenDecoder,
                    onOpenPreview = onOpenPreview,
                    onOpenEncoder = onOpenEncoder,
                )

                MainTab.Settings -> SettingsTab(
                    dark = dark,
                    backdrop = backdrop,
                    inner = inner,
                    scroll = settingsScroll,
                    outputRoot = outputRoot,
                    outputIsCustom = outputIsCustom,
                    onOutputRootChange = { root, custom ->
                        outputRoot = root
                        outputIsCustom = custom
                    },
                    onForcePredictiveBackChange = onForcePredictiveBackChange,
                    settingsViewModel = settingsViewModel,
                )

                MainTab.About -> AboutTab(
                    dark = dark,
                    backdrop = backdrop,
                    inner = inner,
                    scroll = aboutScroll,
                    onOpenLicense = onOpenLicense,
                    onOpenChangelog = onOpenChangelog,
                    onOpenIssues = onOpenIssues,
                    onOpenAuthor = onOpenAuthor,
                )
            }
        }
    }
}
