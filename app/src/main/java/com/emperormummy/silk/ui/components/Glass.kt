package com.emperormummy.silk.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 液态玻璃视觉的三块积木：
 * 1. [MiuixFlowLightBackground]：被 `layerBackdrop` 录制成背景图层的动态流光（AGSL 着色器）；
 * 2. [GlassPanel]：用 `drawBackdrop` + `miuix-blur` 把背景模糊后贴在面板上，
 *    再叠加染色与高光描边（自己画的 1dp 渐变描边），得到 HyperOS 的"液态玻璃"质感；
 * 3. [GlassScaffold]：把两者和 Miuix 的 Scaffold 串起来，页面直接用即可。
 *
 * 若设备的 RuntimeShader 不可用（或 AGSL 编译失败），背景会回退到改造前的极光渐变，
 * `drawBackdrop` 内部也会退化为不模糊，此时 [GlassPanel] 的纯色 fallback 仍然保证内容可读。
 */
@Composable
fun AuroraBackground(
    backdrop: LayerBackdrop,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    // 背景本体在 FlowLightBackground.kt：
    // 开（默认）= Miuix 官方示例的 HyperOS 3 动态流光着色器；
    // 关 = 改造前的极光渐变，切换只影响背景，其它视觉不变。
    if (LocalFlowBackgroundEnabled.current) {
        MiuixFlowLightBackground(backdrop = backdrop, dark = dark, modifier = modifier)
    } else {
        LegacyAuroraBackground(backdrop = backdrop, dark = dark, modifier = modifier)
    }
}

/**
 * 页面骨架：流光背景 + Miuix Scaffold。
 *
 * 结构照搬 miuix 官方示例（`example/shared/.../GlassPage.kt` 与
 * `docs/demo/.../GlassTopAppBarDemo.kt`）：
 *
 * ```
 * Scaffold(containerColor = Transparent, topBar = { GlassTopAppBar(backdrop = pageLayer) }) {
 *     Box(Modifier.fillMaxSize().layerBackdrop(pageLayer)) {   // 页面层：背景 + 内容
 *         AuroraBackground(backdrop = panelLayer)              // 背景也是它的孩子
 *         content
 *     }
 * }
 * ```
 *
 * 关键在于**图层挂在内容容器上、背景是它的第一个孩子**：顶栏在图层外面，
 * 所以 `GlassTopAppBar(progressiveBlur = true)` 能把"流光背景 + 从栏下滑过的内容"
 * 一起糊掉。（只采样内容时卡片间空档是透明的，糊出来是一个个洞。）
 *
 * 同时保留一个只录背景的 [panelLayer] 给内容里的玻璃面板：
 * 面板自己在页面层里，采样页面层会命中"自采样"（Miuix 会直接跳过，面板变成空的）。
 *
 * @param topBar 顶栏插槽，参数是**页面层**（背景 + 内容），直接交给 `GlassTopAppBar`
 * @param floatingToolbar 悬浮底栏（miuix 的 `Scaffold.floatingToolbar` 插槽，BottomCenter），
 *   同样拿到页面层，因此底栏折射的是"背景 + 从它底下滑过的内容"
 * @param content 页面内容，参数是**只录背景的层**，交给 [GlassPanel]
 */
@Composable
fun GlassScaffold(
    dark: Boolean,
    modifier: Modifier = Modifier,
    topBar: @Composable (backdrop: LayerBackdrop) -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingToolbar: @Composable (backdrop: LayerBackdrop) -> Unit = {},
    content: @Composable (backdrop: LayerBackdrop, innerPadding: PaddingValues) -> Unit,
) {
    // 页面层：背景 + 内容，给顶栏/底栏用
    val pageLayer = rememberLayerBackdrop()
    // 背景层：只录流光，给内容里的玻璃面板用
    val panelLayer = rememberLayerBackdrop()
    Scaffold(
        modifier = modifier,
        topBar = { topBar(pageLayer) },
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
        floatingToolbar = { floatingToolbar(pageLayer) },
        containerColor = Color.Transparent,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(pageLayer),
        ) {
            AuroraBackground(backdrop = panelLayer, dark = dark)
            content(panelLayer, innerPadding)
        }
    }
}

/**
 * 液态玻璃面板。
 *
 * @param backdrop 由 [GlassScaffold] 提供的背景图层
 * @param cornerRadius 圆角
 * @param blurRadius 背景模糊半径（dp 语义，内部会按屏幕密度换算成像素）
 * @param onClick 传入后整块面板可点击
 */
@Composable
fun GlassPanel(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    dark: Boolean = true,
    cornerRadius: Dp = GlassDefaults.PanelRadius,
    blurRadius: Dp = GlassDefaults.PanelBlur,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val density = LocalDensity.current.density
    val blurPx = blurRadius.value * density
    val surfaceTint = if (dark) Color(0x1FFFFFFF) else Color(0xB3FFFFFF)
    val fallbackFill = if (dark) Color(0xE60E141F) else Color(0xF2F5F8FD)
    val strokeTop = if (dark) 0.22f else 0.85f
    val strokeBottom = if (dark) 0.04f else 0.30f
    val radiusPx = with(LocalDensity.current) { cornerRadius.toPx() }

    val chain = modifier
        .clip(shape)
        // 纯色兜底：RuntimeShader 不可用时至少还有底色
        .background(fallbackFill)
        .drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = { blur(blurPx) },
            onDrawSurface = {
                drawRect(surfaceTint)
                drawGlassStroke(radiusPx, strokeTop, strokeBottom)
            },
        )
        // 点击态放在模糊之后，水波纹才不会被玻璃盖住
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(contentPadding)

    Column(modifier = chain, content = content)
}

/**
 * 把页面同款液态玻璃套到 miuix 弹窗上。
 *
 * `OverlayDialog` 的 `surface` 参数是用来替换默认 `squircleSurface` 的，这里用和
 * [GlassPanel] **完全一致**的配方：模糊背景层 + 半透明染色 + 1dp 高光描边，
 * 弹窗因此和页面里的卡片是同一种材质。
 *
 * 两个前提都已核实：
 * 1. miuix 的 `DialogEntry` 是同一窗口里的一个 `Box`（不是独立 Dialog 窗口），
 *    所以页面录制的这层 `LayerBackdrop` 在弹窗里依然可以采样；
 * 2. `DialogSurfaceScope` 的 `scrimColor` 只是压暗色，我们的 `backdrop` 只录了极光背景，
 *    天然不含它，不需要额外剔除。
 *
 * @param cornerRadius 由 `DialogSurfaceScope.cornerRadius` 传入（宿主已按屏幕适配过）
 */
@Composable
fun Modifier.glassDialogSurface(
    backdrop: LayerBackdrop,
    dark: Boolean,
    cornerRadius: Dp,
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    val density = LocalDensity.current.density
    val blurPx = GlassDefaults.PanelBlur.value * density
    val radiusPx = with(LocalDensity.current) { cornerRadius.toPx() }
    val tint = if (dark) Color(0x1FFFFFFF) else Color(0xB3FFFFFF)
    val fallback = if (dark) Color(0xE60E141F) else Color(0xF2F5F8FD)
    val strokeTop = if (dark) 0.22f else 0.85f
    val strokeBottom = if (dark) 0.04f else 0.30f

    return this
        .clip(shape)
        // 纯色兜底：RuntimeShader 不可用时至少还有底色，不会变成透明窗口
        .background(fallback)
        .drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = { blur(blurPx) },
            onDrawSurface = {
                drawRect(tint)
                drawGlassStroke(radiusPx, strokeTop, strokeBottom)
            },
        )
}

/** 玻璃面板内部的次级条目（列表行）。 */
@Composable
fun GlassRow(
    backdrop: LayerBackdrop,
    dark: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(GlassDefaults.RowRadius)
    val density = LocalDensity.current.density
    val blurPx = GlassDefaults.RowBlur.value * density
    val tint = if (dark) Color(0x14FFFFFF) else Color(0x8CFFFFFF)
    val fallback = if (dark) Color(0x66101824) else Color(0xCCF2F5FA)
    val strokeTop = if (dark) 0.14f else 0.70f
    val strokeBottom = if (dark) 0.02f else 0.20f
    val radiusPx = with(LocalDensity.current) { GlassDefaults.RowRadius.toPx() }

    val chain = modifier
        .clip(shape)
        .background(fallback)
        .drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = { blur(blurPx) },
            onDrawSurface = {
                drawRect(tint)
                drawGlassStroke(radiusPx, strokeTop, strokeBottom)
            },
        )
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(PaddingValues(horizontal = 16.dp, vertical = 14.dp))

    Column(modifier = chain, content = content)
}

/** 面板内的图标底座：使用 miuix-squircle 的连续圆角。 */
@Composable
fun GlassIconTile(
    modifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.primary,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .squircleBackground(color = tint.copy(alpha = 0.18f), cornerRadius = 15.dp)
            .padding(11.dp),
    ) {
        content()
    }
}

/**
 * 玻璃模糊强度的统一取值（dp），避免不同设备上模糊过重或过轻。
 * 模糊半径与 GPU 离屏采样成本直接相关：22dp/14dp 在动态背景上叠加多卡片时会让中端 GPU 掉帧，
 * 收敛到 16dp/10dp 保持磨砂质感的同时显著降低模糊着色开销。
 */
object GlassDefaults {
    val PanelRadius: Dp = 26.dp
    val RowRadius: Dp = 18.dp
    val PanelBlur: Dp = 16.dp
    val RowBlur: Dp = 10.dp
}

/**
 * 玻璃边缘的 1dp 高光描边：顶部亮、底部暗，模拟光在厚玻璃边缘的折射。
 *
 * 0.9.5 起 miuix 移除了 `blur.highlight`，改成在这里用 `onDrawSurface` 自己画，
 * 效果等价，还少一个依赖。
 */
private fun DrawScope.drawGlassStroke(radiusPx: Float, topAlpha: Float, bottomAlpha: Float) {
    val stroke = 1.dp.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(Color.White.copy(alpha = topAlpha), Color.White.copy(alpha = bottomAlpha)),
        ),
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
        cornerRadius = CornerRadius((radiusPx - stroke / 2f).coerceAtLeast(0f)),
        style = Stroke(width = stroke),
    )
}
