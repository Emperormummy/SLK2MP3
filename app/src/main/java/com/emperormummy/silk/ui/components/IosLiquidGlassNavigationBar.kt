// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
//
// 本文件是 Mishka（https://github.com/YuKongA/Mishka）中
// `app/src/main/kotlin/top/yukonga/mishka/ui/component/liquid/LiquidGlassNavigationBar.kt`
// 的**逐行移植**（原作者标注 Apache-2.0，并注明改编自 Kyant0/AndroidLiquidGlass）。
//
// 之所以照抄而不再"照着效果重写"：这套底栏的手感不是几个参数能凑出来的，
// 而是下面这些细节互相咬合的结果——
//
// 1. **珠子覆盖到哪里，哪里才变蓝**：可见的那排文字永远是 `onSurface`；另外录一层
//    `alpha(0f)` + `layerBackdrop(tabsBackdrop)` 的**同一排**（颜色是 primary），
//    珠子采样的是 `CombinedBackdrop(页面, tabsBackdrop)`。于是只有珠子底下的那一小块
//    采样到了蓝色文字，珠子滑过去，蓝色就跟着走。任何"按索引改颜色"的写法都做不出这种
//    边界随珠子边缘弯曲、还被透镜放大的效果。
// 2. **按压的物理**：`DampedDragAnimation` 里的五条 spring（value 1/1000、velocity 0.5/300、
//    press 1/1000、scaleX 0.6/250、scaleY 0.7/250）加上 `release()` 先等珠子滑到位再缩回去。
// 3. **果冻**：`velocity / 10` 后 `scaleX /= 1 - v*0.75`、`scaleY *= 1 - v*0.25`，
//    速度来自 `VelocityTracker` 而不是逐帧差分。
// 4. **按压高光**：`InteractiveHighlight` 的光斑跟着手指在玻璃里走（Plus 混合）。
// 5. **宽度**：两侧各 44dp（无文字 60dp），再用 `(maxWidth - 48dp*项数 - 8dp)/2` 兜底，
//    所以窄屏也不会挤破最小触控宽度。
//
// 移植时的改动只有三处，且都不影响观感：
// - 包名；`NavigationItem` → 本项目的 [IosTabItem]（rc06 的图标是 `VariableSymbol`）；
// - `Icon(imageVector=...)` → `MiuixSymbol(...)`（rc06 的 `Symbol` 不传 tint 会落到纯黑）；
// - 去掉 miuix 内部 API `InternalNavigationBarApi` / `navigationBarBottomPadding()`
//   （本工程 rc06 里没有这两个符号，底部间距由宿主 `Scaffold.floatingToolbar` 负责）。

package com.emperormummy.silk.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.emperormummy.silk.ui.components.animation.DampedDragAnimation
import com.emperormummy.silk.ui.components.animation.InteractiveHighlight
import com.emperormummy.silk.ui.components.liquid.InnerShadow
import com.emperormummy.silk.ui.components.liquid.innerShadow
import com.emperormummy.silk.ui.components.liquid.lens
import com.emperormummy.silk.ui.components.liquid.rememberCombinedBackdrop
import com.emperormummy.silk.ui.components.liquid.vibrancy
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** 底栏的一项：图标 + 文字（规范要求窄屏底栏显示图标和文字）。 */
@Immutable
data class IosTabItem(
    val icon: VariableSymbol,
    val label: String,
)

// kotlin.math.TAU 在本工程的 Kotlin 标准库里不可用（仅 2.1+ 提供），这里直接写常量
private const val TAU: Float = 6.2831855f

/**
 * 胶囊本体的最大宽度。
 *
 * 上游按「两侧各留 44dp」算宽度，3 项在常见手机上会拉到 320dp 出头，三项之间空得发飘；
 * 这里加一个上限把底栏收窄（窄屏时仍由「每项至少 48dp」兜底，不会被挤破）。
 * 觉得还宽/还窄，只调这一个数即可，其它材质与手感参数都不受影响。
 */
private val PreferredMaxBarWidth = 252.dp

private val LocalIosTabScale = staticCompositionLocalOf { { 1f } }

private val iosIndicatorSpecular: EdgeStroke = EdgeStroke(
    width = 1.dp,
    bevel = 2.0.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(
        x = 0.5f,
        y = -0.3f,
        z = -0.05f,
        color = Color.White,
        intensity = 1f,
    ),
    secondary = EdgeLightSource(
        x = 0.5f,
        y = 0.8f,
        z = -0.5f,
        color = Color.White,
        intensity = 0.4f,
    ),
    peak = EdgePeak.Axial,
)

// 与 HighlightStyle.kt 的 LIGHT_REF 保持同步。
private const val LIGHT_REF_X = 0.5f
private const val LIGHT_REF_Y = 0.7f
private const val GRAVITY_DIR_THRESHOLD_SQ = 0.01f // |g_xy| > 0.1，约 6° 倾斜

// 重力方向角量化步进（3°）：小于一个步进的方向变化肉眼不可辨，不值得一次重绘。
private val GRAVITY_ANGLE_STEP_RAD = TAU / 120

/**
 * 返回屏幕平面内重力方向角（弧度，已量化到 3° 步进）的 [State]。
 *
 * 刻意只返回 State 而不在组合期读值：传感器以约 50Hz 无节流写入 tilt 快照状态，
 * 若在组合期读取，失效会上浮到整个调用方作用域造成每 tick 重组。消费方应把
 * `State.value` 的读取下沉到 drawBackdrop 的 highlight lambda 内（绘制阶段求值），
 * 让传感器更新只触发 draw 失效；computedStateOf 的等值去重再把 draw 失效频率
 * 从传感器速率降到方向真正跨过量化步进时。
 */
@Composable
private fun rememberQuantizedGravityAngle(): State<Float> {
    val tiltState = rememberDeviceTilt()
    return remember(tiltState) {
        computedStateOf {
            val tilt = tiltState.value
            val gx = tilt.gravityX
            val gy = tilt.gravityY
            val gMagSq = gx * gx + gy * gy
            if (gMagSq > GRAVITY_DIR_THRESHOLD_SQ) {
                (atan2(gy, gx) / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
            } else {
                // 近水平放置时屏幕平面内的重力分量方向不稳定，固定指向 (0, -1)
                -TAU / 4f
            }
        }
    }
}

/** 由量化后的重力方向角计算双峰高光的主次光源位置，并在其上叠加 [extraDegrees] 的额外旋转。 */
@Composable
private fun rememberGravityRotatedStroke(
    base: EdgeStroke,
    extraDegrees: Float,
): State<EdgeStroke> {
    val gravityAngle = rememberQuantizedGravityAngle()
    return remember(gravityAngle, base, extraDegrees) {
        computedStateOf {
            val rad = gravityAngle.value + extraDegrees * (TAU / 360f)
            val opposite = rad + TAU / 2f
            base.copy(
                primary = base.primary.copy(
                    x = LIGHT_REF_X + cos(rad),
                    y = LIGHT_REF_Y + sin(rad),
                ),
                secondary = base.secondary.copy(
                    x = LIGHT_REF_X + cos(opposite),
                    y = LIGHT_REF_Y + sin(opposite),
                ),
            )
        }
    }
}

/**
 * iOS 液态玻璃悬浮底栏（Mishka 同款）。
 *
 * @param items 图标 + 文字
 * @param selectedIndex 当前项
 * @param onItemClick 切换回调（拖动松手吸附后也会回调）
 * @param backdrop 底栏要采样的图层：`GlassScaffold` 传下来的页面层（流光背景 + 内容）
 * @param isBlurActive 是否走玻璃材质（关掉则退化成实心胶囊 + 主色半透明指示块）
 * @param isDark 深色主题（决定投影强度与珠子静止时的染色）
 * @param showLabels 是否显示文字（false 时栏高 56dp、珠子 48dp）
 * @param badge 每项的角标（本项目暂未用，保留签名以便与上游对齐）
 */
@Composable
internal fun IosLiquidGlassNavigationBar(
    items: List<IosTabItem>,
    selectedIndex: Int,
    onItemClick: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    isBlurActive: Boolean,
    isDark: Boolean,
    showLabels: Boolean,
    modifier: Modifier = Modifier,
    badge: (Int) -> (@Composable () -> Unit)? = { null },
) {
    if (items.isEmpty()) return

    val pillShape = remember { CircleShape }
    val accentColor = MiuixTheme.colorScheme.primary
    val tabContentColor = MiuixTheme.colorScheme.onSurface
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    val containerColor = if (isBlurActive) surfaceContainer.copy(alpha = 0.4f) else surfaceContainer

    val tabsBackdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    val tabsCount = items.size

    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var totalWidthPx by remember { mutableFloatStateOf(0f) }

    val offsetAnimation = remember { Animatable(0f) }
    val rubberBandPx = with(density) { 4.dp.toPx() }
    val panelOffset by remember(rubberBandPx) {
        computedStateOf {
            if (totalWidthPx == 0f) {
                0f
            } else {
                val fraction = (offsetAnimation.value / totalWidthPx).coerceIn(-1f, 1f)
                rubberBandPx * fraction.sign * EaseOut.transform(abs(fraction))
            }
        }
    }

    var currentIndex by remember { mutableIntStateOf(selectedIndex) }
    val onItemClickUpdated by rememberUpdatedState(onItemClick)

    fun indexAt(positionX: Float): Int {
        if (tabWidthPx == 0f) return currentIndex
        val horizontalPaddingPx = with(density) { 4.dp.toPx() }
        val logicalX = if (isLtr) positionX else totalWidthPx - positionX
        return ((logicalX - horizontalPaddingPx) / tabWidthPx)
            .toInt()
            .coerceIn(0, tabsCount - 1)
    }

    val dampedDrag = remember(animationScope, tabsCount, density, isLtr) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 78f / 56f,
            canDrag = { offset ->
                offset.x in 0f..totalWidthPx
            },
            onDragStarted = { position -> updateValue(indexAt(position.x).toFloat()) },
            onDragStopped = {
                val targetIndex = targetValue.roundToInt().coerceIn(0, tabsCount - 1)
                if (currentIndex != targetIndex) {
                    currentIndex = targetIndex
                    onItemClickUpdated(targetIndex)
                }
                updateValue(targetIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDragCancelled = {
                updateValue(currentIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDrag = { _, dragAmount ->
                if (tabWidthPx > 0f && dragAmount.x != 0f) {
                    updateValue(
                        (targetValue + dragAmount.x / tabWidthPx * if (isLtr) 1f else -1f)
                            .coerceIn(0f, (tabsCount - 1).toFloat()),
                    )
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            },
        )
    }

    LaunchedEffect(selectedIndex) {
        if (currentIndex != selectedIndex) {
            currentIndex = selectedIndex
            dampedDrag.animateToValue(selectedIndex.toFloat())
        }
    }

    fun activateTab(index: Int) {
        if (index !in 0 until tabsCount) return
        if (currentIndex != index) {
            currentIndex = index
            onItemClickUpdated(index)
        }
        dampedDrag.animateToValue(index.toFloat())
    }

    // dampedDrag 必须在 remember 键里：density 变化（如 DPI 缩放调整）会重建 dampedDrag，
    // 若本实例存活，position lambda 捕获的仍是旧 dampedDrag（其 value 已冻结）与旧 panelOffset
    // 委托，按压高亮不再跟手；以 dampedDrag 身份为键重建可同时刷新这两处捕获。
    val interactiveHighlight = remember(animationScope, tabWidthPx, dampedDrag) {
        InteractiveHighlight(
            animationScope = animationScope,
            position = { layerSize, _ ->
                Offset(
                    x = if (isLtr) {
                        (dampedDrag.value + 0.5f) * tabWidthPx + panelOffset
                    } else {
                        layerSize.width - (dampedDrag.value + 0.5f) * tabWidthPx + panelOffset
                    },
                    y = layerSize.height / 2f,
                )
            },
        )
    }

    // 仅持有 State，不在组合期读值；在下方 onDrawFront（绘制阶段）内消费，
    // 使传感器更新只触发 draw 失效而非整个导航栏作用域的重组。
    val baseStroke = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = -45f)
    val pillStroke = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = 90f)

    val combinedBackdrop = backdrop?.let { rememberCombinedBackdrop(it, tabsBackdrop) }

    val containerHeight = if (showLabels) 62.dp else 56.dp
    val indicatorHeight = if (showLabels) 54.dp else 48.dp
    val preferredHorizontalPadding = if (showLabels) 44.dp else 60.dp

    val tabsContent: @Composable RowScope.() -> Unit = {
        val tabScale = LocalIosTabScale.current
        items.forEachIndexed { index, item ->
            Column(
                modifier = Modifier
                    .semantics(mergeDescendants = true) {
                        selected = index == currentIndex
                        role = Role.Tab
                        onClick {
                            activateTab(index)
                            true
                        }
                    }
                    .onKeyEvent { event ->
                        val activationKey = event.key == Key.Enter ||
                                event.key == Key.NumPadEnter || event.key == Key.Spacebar
                        if (activationKey) {
                            if (event.type == KeyEventType.KeyUp) activateTab(index)
                            true
                        } else {
                            false
                        }
                    }
                    .focusable()
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val s = tabScale()
                        scaleX = s
                        scaleY = s
                    },
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                horizontalAlignment = CenterHorizontally,
            ) {
                BadgedBox(badge = { badge(index)?.invoke() }) {
                    MiuixSymbol(
                        symbol = item.icon,
                        modifier = Modifier.size(if (showLabels) 22.dp else 24.dp),
                        // 显示 label 时图标为纯装饰（相邻 label 已描述该项），置 null 避免 TalkBack 重复朗读。
                        contentDescription = if (showLabels) null else item.label,
                    )
                }
                if (showLabels) {
                    Text(
                        text = item.label,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // 显式取 LocalContentColor：可见那排是 onSurface，隐形那排（供珠子采样）
                        // 是 primary，所以珠子滑到谁身上，谁的文字才变蓝。
                        color = LocalContentColor.current,
                    )
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .windowInsetsPadding(
                    WindowInsets.displayCutout.union(WindowInsets.navigationBars)
                        .only(WindowInsetsSides.Horizontal),
                )
                .fillMaxWidth(),
        ) {
            // 胶囊宽度：Mishka 原文只按「两侧各 44dp」留白，3 项在 411dp 屏上会拉到 323dp，
            // 项与项之间空得太开。这里在保持它全部手感/材质不变的前提下，再压一个宽度上限，
            // 窄屏仍然受「每项至少 48dp」兜底（下面那条 minBarWidth），不会把文字挤没。
            val minBarWidth = (48.dp * tabsCount + 8.dp).coerceAtMost(maxWidth)
            val barWidth = (maxWidth - preferredHorizontalPadding * 2)
                .coerceAtMost(PreferredMaxBarWidth)
                .coerceAtLeast(minBarWidth)
                .coerceAtMost(maxWidth)
            val horizontalPadding = ((maxWidth - barWidth) / 2).coerceAtLeast(0.dp)
            Row(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(horizontalPadding)
                        .height(containerHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    CompositionLocalProvider(LocalContentColor provides tabContentColor) {
                        Row(
                            modifier = Modifier
                                .selectableGroup()
                                .onSizeChanged { coords ->
                                    totalWidthPx = coords.width.toFloat()
                                    val contentWidthPx = totalWidthPx - with(density) { 8.dp.toPx() }
                                    tabWidthPx = (contentWidthPx / tabsCount).coerceAtLeast(0f)
                                }
                                .graphicsLayer { translationX = panelOffset }
                                .dropShadow(
                                    shape = pillShape,
                                    shadow = Shadow(
                                        radius = 10.dp,
                                        color = Color.Black,
                                        alpha = if (isDark) 0.2f else 0.1f,
                                    ),
                                )
                                .then(
                                    if (isBlurActive && backdrop != null) {
                                        Modifier.drawBackdrop(
                                            backdrop = backdrop,
                                            shape = { pillShape },
                                            effects = {
                                                padding = maxOf(padding, 40.dp.toPx())
                                                vibrancy()
                                                blur(
                                                    4.dp.toPx(),
                                                    4.dp.toPx(),
                                                )
                                                lens(
                                                    refractionHeight = 24.dp.toPx(),
                                                    refractionAmount = 24.dp.toPx(),
                                                )
                                            },
                                            onDrawFront = {
                                                drawEdgeStroke(
                                                    shape = pillShape,
                                                    stroke = baseStroke.value,
                                                    alpha = 0.75f,
                                                )
                                            },
                                            layerBlock = {
                                                val width = size.width.coerceAtLeast(1f)
                                                val s = lerp(1f, 1f + 16.dp.toPx() / width, dampedDrag.pressProgress)
                                                scaleX = s
                                                scaleY = s
                                            },
                                            onDrawSurface = { drawRect(containerColor) },
                                        )
                                    } else {
                                        Modifier.background(containerColor, pillShape)
                                    },
                                )
                                .then(
                                    if (isBlurActive) {
                                        interactiveHighlight.modifier.then(interactiveHighlight.gestureModifier)
                                    } else Modifier
                                )
                                .then(dampedDrag.modifier)
                                .height(containerHeight)
                                .padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = tabsContent,
                        )
                    }

                    if (isBlurActive && backdrop != null) {
                        CompositionLocalProvider(
                            LocalIosTabScale provides { lerp(1f, 1.2f, dampedDrag.pressProgress) },
                            LocalContentColor provides accentColor,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clearAndSetSemantics {}
                                    .alpha(0f)
                                    .layerBackdrop(tabsBackdrop)
                                    .graphicsLayer { translationX = panelOffset }
                                    .drawBackdrop(
                                        backdrop = backdrop,
                                        shape = { pillShape },
                                        effects = {
                                            vibrancy()
                                            blur(4.dp.toPx(), 4.dp.toPx())
                                            lens(
                                                refractionHeight = 24.dp.toPx(),
                                                refractionAmount = 24.dp.toPx(),
                                            )
                                        },
                                        onDrawSurface = { drawRect(containerColor) },
                                    )
                                    .then(interactiveHighlight.modifier)
                                    .height(indicatorHeight)
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                content = tabsContent,
                            )
                        }
                    }

                    if (tabWidthPx > 0f) {
                        val tabWidthDp = with(density) { tabWidthPx.toDp() }
                        if (isBlurActive && combinedBackdrop != null) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .graphicsLayer {
                                        val singleTabWidth = tabWidthPx
                                        val progressOffset = dampedDrag.value * singleTabWidth
                                        translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                                    }
                                    .drawBackdrop(
                                        backdrop = combinedBackdrop,
                                        shape = { pillShape },
                                        effects = {
                                            val progress = dampedDrag.pressProgress
                                            lens(
                                                refractionHeight = 10.dp.toPx() * progress,
                                                refractionAmount = 14.dp.toPx() * progress,
                                                depthEffect = true,
                                                chromaticAberration = 0.5f,
                                            )
                                        },
                                        onDrawFront = {
                                            drawEdgeStroke(
                                                shape = pillShape,
                                                stroke = pillStroke.value,
                                                alpha = dampedDrag.pressProgress,
                                            )
                                        },
                                        layerBlock = {
                                            scaleX = dampedDrag.scaleX
                                            scaleY = dampedDrag.scaleY
                                            val v = dampedDrag.velocity / 10f
                                            scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                                            scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                                        },
                                        onDrawSurface = {
                                            val progress = dampedDrag.pressProgress
                                            drawRect(
                                                color = if (!isDark) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f),
                                                alpha = 1f - progress,
                                            )
                                            drawRect(Color.Black.copy(alpha = 0.03f * progress))
                                        },
                                    )
                                    .innerShadow(shape = pillShape) {
                                        InnerShadow(
                                            radius = 8.dp * dampedDrag.pressProgress,
                                            color = Color.Black.copy(alpha = 0.15f),
                                            alpha = dampedDrag.pressProgress,
                                        )
                                    }
                                    .height(indicatorHeight)
                                    .width(tabWidthDp),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .graphicsLayer {
                                        val progressOffset = dampedDrag.value * tabWidthPx
                                        translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                                    }
                                    .clip(pillShape)
                                    .background(accentColor.copy(alpha = 0.15f), pillShape)
                                    .height(indicatorHeight)
                                    .width(tabWidthDp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                CompositionLocalProvider(LocalContentColor provides accentColor) {
                                    Row(
                                        modifier = Modifier
                                            .clearAndSetSemantics {}
                                            .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                            .requiredWidth(with(density) { (totalWidthPx - 8.dp.toPx()).toDp() })
                                            .height(indicatorHeight)
                                            .graphicsLayer {
                                                val progressOffset = dampedDrag.value * tabWidthPx
                                                translationX = if (isLtr) -progressOffset else progressOffset
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        content = tabsContent,
                                    )
                                }
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .width(horizontalPadding)
                        .height(containerHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
                )
            }
        }
    }
}
