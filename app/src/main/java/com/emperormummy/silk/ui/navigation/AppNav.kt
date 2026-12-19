package com.emperormummy.silk.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.emperormummy.silk.ui.components.LocalFlowBackgroundEnabled
import com.emperormummy.silk.ui.components.drawSilkBackgroundCover
import com.emperormummy.silk.ui.components.warmUpSilkBackgroundCover
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavCornerClipMode
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.runtime.NavChange
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavSwipeEdge
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import kotlin.math.roundToInt

/**
 * 应用内的页面。
 *
 * [Home] 是主界面（三个 Tab：转换 / 设置 / 关于），[Decode] / [Encode] / [License] 都是
 * 压在它上面的二级页——二级页全屏、没有底部悬浮栏，返回时整页退场。
 */
enum class Screen : NavKey { Home, Decode, Encode, License }


/**
 * 栈的持久化：只存 [Screen.name] 列表。
 *
 * 不用 miuix 的 `rememberNavBackStack`：它内部走 kotlinx.serialization 的
 * `serializer<List<T>>()`，要求路由类型是 `@Serializable`（还要加序列化插件）。
 * 这里的路由就是一个 4 值枚举，手写 Saver 更省事，也不会给构建引入新插件。
 */
private val NavStackSaver: Saver<NavBackStack, List<String>> = Saver(
    save = { stack -> stack.mapNotNull { key -> (key as? Screen)?.name } },
    restore = { names -> restoreStack(names) },
)

/** 把存下来的名字还原成栈；任何非法值都丢掉，空栈回退到 [Screen.Home]。 */
private fun restoreStack(names: List<String>): NavBackStack {
    val restored: List<NavKey> = names
        .mapNotNull { name -> runCatching { Screen.valueOf(name) }.getOrNull() }
        .ifEmpty { listOf(Screen.Home) }
    // SnapshotStateList<Screen> 不能当 SnapshotStateList<NavKey> 用（不变型），
    // 所以先建一个 NavKey 的列表再 addAll，而不是 restored.toMutableStateList()
    return mutableStateListOf<NavKey>().apply { addAll(restored) }
}

/**
 * Activity 生命周期的页面栈（进程被杀 / 转屏后能回到原来那一页）。
 *
 * 注意这里返回的是**普通可变状态列表**：调用方直接 `add` / `removeAt` 即可，
 * 所有转场动画与预测性返回都由 [NavDisplay] 订阅这个列表完成。
 */
@Composable
fun rememberAppBackStack(): NavBackStack =
    rememberSaveable(saver = NavStackSaver) { restoreStack(emptyList()) }

/**
 * 页面容器：把 [backStack] 画成可滑动的页面栈，并接管返回（含预测性返回）。
 *
 * 完全不自己处理返回事件——不注册 `OnBackPressedCallback`、不挂 `BackHandler`、
 * 不做自绘横滑手势。`NavDisplay` 内部会：
 * - 栈深 > 1 时通过 navigationevent 注册预测返回，把手势进度 1:1 映射成 `animatedTop`；
 * - 栈深 == 1 时不注册（`enabled = backStack.size > 1`），返回事件直接落到系统，
 *   由系统播「退出应用」的预测动画；
 * - 容器上还挂了一层「全屏横滑返回」（内部 `Modifier.navSwipeDismiss`，不是只贴边的热区），
 *   与系统手势共用同一个驱动值，两条路看到的动画完全一致。
 *
 * @param backStack 页面栈，至少要有 1 个元素
 * @param modifier 宿主的 Modifier
 * @param style 返回方向的动画风格，默认 [BackAnimationStyle.Miuix]（保持改造前的观感）；
 *   切换时只是换一个 [NavTransition] 实例，下一次绘制就生效，不需要 recreate。
 *   放在 `modifier` 之后是为了满足 Compose 的 `ModifierParameter` 规范（modifier 必须是第一个
 *   可选参数），调用方全部用具名参数，因此顺序不影响可读性
 * @param content 单页内容；ViewModel 作用域已被钉回 Activity（见下面的注释）
 */
@Composable
fun AppNavHost(
    backStack: NavBackStack,
    modifier: Modifier = Modifier,
    style: BackAnimationStyle = BackAnimationStyle.Miuix,
    content: @Composable (Screen) -> Unit,
) {
    // NavDisplay 明确要求非空栈；理论上 Saver 已经保证，这里只是防御性返回
    if (backStack.isEmpty()) return

    val layoutDirection = LocalLayoutDirection.current
    val cornerRadius = rememberNavSystemCornerRadius()

    // 物理方向，不随布局镜像：LTR 的「返回」是手指向右划，RTL 是向左划
    val swipeDirection = if (layoutDirection == LayoutDirection.Rtl) {
        NavSwipeDirection.RightToLeft
    } else {
        NavSwipeDirection.LeftToRight
    }

    val dark = isSystemInDarkTheme()

    // 「动态流光背景」开关：ChatGPT 渐隐中间那块补背景必须跟着一起退化（极光渐变），
    // 否则关掉流光时拼缝处会对不上色。由 MainActivity 通过 CompositionLocal 下发。
    val flowEnabled = LocalFlowBackgroundEnabled.current

    // 提前把补背景用的着色器编译好：首次编译发生在第一帧 draw 里，
    // 不预热的话就会卡在返回手势的第一帧（页面背景那份在进页面时就编好了，不受影响）。
    LaunchedEffect(style, flowEnabled) {
        if (style == BackAnimationStyle.ChatGptFade && flowEnabled) warmUpSilkBackgroundCover()
    }

    // 3D 翻转返回的苦力怕彩蛋要用：各 entry 的 scope 由 transformEntry 记进来，
    // 背景层在绘制阶段读实时进度（延迟读，不触发重组，见 FlipCreeper.kt）。
    val flipProbe = remember { FlipBackProbe() }

    // 两种路径都用 Kotlin 接口委托：Miuix 直接委托 MiuixDefault（只覆写 dismissDirection，
    // 预设里它是 None，也就是默认不允许横滑返回）；其余 20 种风格见 customBackTransition()。
    // style 是 remember 的 key：切换风格只重建这个 transition 实例。
    val transition: NavTransition =
        remember(layoutDirection, swipeDirection, style, cornerRadius, dark, flowEnabled) {
            val base: NavTransition = when (style) {
                BackAnimationStyle.Miuix -> object : NavTransition by NavTransitions.MiuixDefault {
                    override val dismissDirection: NavSwipeDirection = swipeDirection
                }

                else -> customBackTransition(
                    style = style,
                    swipeDirection = swipeDirection,
                    systemCornerRadius = cornerRadius,
                    dark = dark,
                    flowEnabled = flowEnabled,
                    probe = flipProbe,
                )
            }
            base
        }

    // dimAmount = 0.1：改造前下层页面被压暗 10%，这里保持同样的观感。
    // cornerClipRadius 跟随设备屏幕圆角（圆角屏才有值，直屏是 0.dp）。
    //
    // backdropColor：宿主在**所有页面之下**铺的一层纯色（静止时被不透明的顶层完全盖住）。
    // ChatGPT 渐隐风格会把页面缩到 0.96、前景页还会横移，露出来的缝隙必须是「页面同色」，
    // 否则露出的是 windowBackground(#070B12)——深色主题下与极光顶部同色看不出来，
    // 浅色主题下就是一道明显的暗边/暗条。
    // 取色与 Glass.kt 的极光背景顶部色（AuroraBackground 里的 `top`）保持一致，改色时两处要同改。
    //
    // 3D 翻转（Flip）风格特殊：它的"空白背景"要被苦力怕彩蛋接管（见 FlipCreeper.kt），
    // 所以这一档让出 backdropColor（Color.Unspecified = 不画那层底色），改由外层的
    // FlipCreeperLayer 铺同色底 + 苦力怕。其余风格保持原来的纯色底。
    val effects: NavDisplayEffects = remember(cornerRadius, dark, style) {
        NavDisplayEffects(
            enableCornerClip = true,
            cornerClipRadius = cornerRadius,
            cornerClipMode = NavCornerClipMode.Leading,
            dimAmount = 0.1f,
            backdropColor = if (style == BackAnimationStyle.Flip) {
                Color.Unspecified
            } else if (dark) {
                AURORA_TOP_DARK
            } else {
                AURORA_TOP_LIGHT
            },
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (style == BackAnimationStyle.Flip) {
            FlipCreeperLayer(probe = flipProbe, dark = dark)
        }
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            onBack = {
                // 栈深 1 时不该被调用（NavDisplay 自己会禁用回调），这里再兜一层，
                // 保证「首页返回」永远交回系统去做退出动画，而不是把栈清空
                if (backStack.size > 1) {
                    backStack.removeAt(backStack.lastIndex)
                }
            },
            transition = transition,
            effects = effects,
        ) {
            entry<Screen>(swipeDismiss = swipeDirection) { screen ->
                /*
                 * ViewModel 作用域钉回 Activity。
                 *
                 * NavDisplay 默认给每个 entry 一个独立的 ViewModelStore（页面出栈就清掉），
                 * 而 DecodeViewModel / EncodeViewModel 的批处理任务跑在 viewModelScope 上：
                 * 用户从解码页返回首页时，entry 卸载 → 批处理被取消，这是不能接受的行为退化。
                 * 显式 provide Activity 作为 LocalViewModelStoreOwner，屏幕里的 `viewModel()`
                 * 就仍然取到 Activity 作用域的那个实例，与改造前完全一致。
                 *
                 * 取不到 ComponentActivity 时（极端情况）就不 provide，退回到 miuix 的 entry 作用域。
                 */
                val context = LocalContext.current
                val activity = context as? ComponentActivity
                if (activity != null) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides activity) {
                        content(screen)
                    }
                } else {
                    content(screen)
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------------------------
 * 返回动画参数（19 种自定义风格共用）
 * ----------------------------------------------------------------------------------------- */

/** 下层视差幅度：与 MiuixDefault 的「1/4 屏」保持一致。 */
private const val PARALLAX_FRACTION: Float = 0.25f

/** Material shared axis 的偏移量：30% 容器尺寸。 */
private const val SHARED_AXIS_FRACTION: Float = 0.3f

/**
 * ChatGPT 渐隐：离场页相对手指的位移倍率。
 * 1.0 = 完全跟手（手指走 1px，页面走 1px）。
 */
private const val CHATGPT_SLIDE_GAIN: Float = 1.00f

/**
 * ChatGPT 渐隐：离场页**溶进背景**的进度。
 *
 * 0.28 × [CHATGPT_SLIDE_GAIN] → 页面走到屏幕约 1/3 处时已经完全看不见了。
 *
 * 这里**不压黑、不压白**：整页 alpha 归零后露出来的是下面那页补上来的同相位流光
 * （见 `drawSilkBackgroundCover`），所以读起来是「二级页溶进背景」，
 * 而不是屏幕中间夹了一块黑屏。
 */
private const val CHATGPT_DISSOLVE_END: Float = 0.28f

/**
 * ChatGPT 渐隐：一级页从流光里**浮现**的进度区间（按 q = 一级页已露出的比例计）。
 *
 * 起点 0.30 紧接 [CHATGPT_DISSOLVE_END]：中间留 0.02 的「纯流光」空档，
 * 保证是「先完全消失，再浮现」，而不是两页文字交叉淡化（那样会重影）。
 */
private const val CHATGPT_BRIGHTEN_START: Float = 0.30f
private const val CHATGPT_BRIGHTEN_END: Float = 0.55f

/**
 * 极光背景的**顶部色**，与 `Glass.kt` 里 `AuroraBackground` 的 `top` 完全同值
 * （深色 #070B12 / 浅色 #EFF3FA）。
 *
 * 用作 [NavDisplayEffects.backdropColor]：页面缩放时露出的缝隙要和页面同色。改 Glass.kt 的
 * 极光配色时，这两个值必须一起改。
 */
internal val AURORA_TOP_DARK: Color = Color(0xFF070B12)
internal val AURORA_TOP_LIGHT: Color = Color(0xFFEFF3FA)

/**
 * 是否处于「返回方向」。
 *
 * `gesture` 在手势释放后到 settle 结束前一直是冻结的非 null 值（见 miuix 的
 * `NavPresentation.gesture`），所以「手势取消后弹回」仍然按返回方向绘制，不会在中途
 * 跳回前进公式；程序化返回（返回键、onBack 回调）没有手势，靠 `change is Pop` 判定。
 *
 * **只能在 defer 读的位置调用**（`graphicsLayer { }` / `scrimFraction`，宿主都在
 * `graphicsLayer` 里求值）：`gesture` 是每个事件新建的实例，组合阶段读会让整个 entry
 * 每帧重组。
 */
internal fun isBackDirection(scope: NavTransitionScope): Boolean =
    scope.gesture != null ||
        scope.change is NavChange.Pop ||
        // 本 app 永远单条出栈，MultiPop 只是兜底：以后改多级 pop 时不会静默走成前进公式
        scope.change is NavChange.MultiPop

/**
 * 自定义返回动画。
 *
 * 除 [BackAnimationStyle.Miuix] 外的所有风格都走这里：几何全部写在**同一个**
 * `graphicsLayer { }` 里（不额外嵌套），返回方向按 [style] 取不同的变换，前进方向逐项复刻
 * [NavTransitions.MiuixDefault]（切换风格不会改变进入页面的观感）。
 *
 * 三个覆写点：
 * - [NavTransition.transformEntry]：见上；
 * - [NavTransition.handlesCornerClip]：**返回常量 true**（组合阶段会被调用，不能读任何每帧值）。
 *   宿主的 leading 圆角裁剪只对 Miuix 风格有意义；这里关掉它，改成返回时由各风格自己决定
 *   （ChatGPT 渐隐自己不管圆角，只补背景），前进时用 [systemCornerRadius] 把宿主的 leading
 *   圆角补回来，保证 push 与默认风格像素级一致；
 * - [NavTransition.scrimFraction]：默认返回 0（大多数风格自带透明度/缩放，不需要再压一层黑幕），
 *   只有 iOS 风格保留 10% 的轻微压暗；前进方向沿用预设。
 *
 * `opaqueDepth` / [NavTransition.transformContent] 仍由 [NavTransitions.MiuixDefault] 委托提供；
 * `motion` 只有弹性/弹跳两种风格换成欠阻尼弹簧，其余用默认。
 *
 * @param style 选中的返回动画
 * @param swipeDirection 横滑返回的物理方向（LTR LeftToRight / RTL RightToLeft）
 * @param systemCornerRadius 设备屏幕圆角，仅用于「前进方向」补回宿主的 leading 圆角裁剪
 * @param dark 深色主题（ChatGPT 渐隐补背景时要选对调色板）
 * @param flowEnabled 「动态流光背景」开关（关掉时补背景要退回极光渐变，否则拼缝处颜色对不上）
 */
private fun customBackTransition(
    style: BackAnimationStyle,
    swipeDirection: NavSwipeDirection,
    systemCornerRadius: Dp,
    dark: Boolean,
    flowEnabled: Boolean,
    probe: FlipBackProbe,
): NavTransition {
    val base: NavTransition = NavTransitions.MiuixDefault
    val settleMotion: NavMotion = when (style) {
        // 欠阻尼弹簧：松手后能明显看到一次回弹/过冲
        BackAnimationStyle.Elastic -> bouncyMotion(damping = 0.55f, stiffness = 420f)
        BackAnimationStyle.Bounce -> bouncyMotion(damping = 0.40f, stiffness = 560f)
        // 无动画：几何是恒等变换，如果还用默认弹簧，页面会在原地停 ~500ms 再消失。
        // 把三个收敛阶段都压到一帧，松手即切换。
        BackAnimationStyle.None -> instantMotion()
        else -> base.motion
    }
    return object : NavTransition by base {

        override val dismissDirection: NavSwipeDirection = swipeDirection

        override val motion: NavMotion = settleMotion

        override fun handlesCornerClip(scope: NavTransitionScope): Boolean = true

        override fun scrimFraction(scope: NavTransitionScope): Float = when {
            !isBackDirection(scope) -> base.scrimFraction(scope)
            // iOS 风格：下层被覆盖时压暗 10%，随着页面揭开逐渐恢复
            // （scope 是「被覆盖的下一层」，d: 1 = 完全覆盖 → 0 = 完全露出，和 Miuix 预设同向）
            style == BackAnimationStyle.IosStyle -> scope.relativeDepth.coerceIn(0f, 1f)
            else -> 0f
        }

        override fun Modifier.transformEntry(scope: NavTransitionScope): Modifier {
            // Flip 彩蛋：把每个 entry 的 scope 记下来，背景层在绘制阶段读实时进度
            // （只存普通列表，不写快照状态，不引起重组）
            if (style == BackAnimationStyle.Flip) probe.record(scope)
            val geometry: Modifier = graphicsLayer {
                // 这里已经是绘制阶段：scope 上的每个读取都是 deferred read，不会触发重组
                val width: Float = scope.layoutSize.width.toFloat()
                val height: Float = scope.layoutSize.height.toFloat()
                val depth: Float = scope.relativeDepth
                val isRtl: Boolean = scope.layoutDirection == LayoutDirection.Rtl
                // 布局方向符号：LTR 的返回往右滑（+1），RTL 往左滑（-1）
                val rtlSign: Float = if (isRtl) -1f else 1f

                if (!isBackDirection(scope)) {
                    // 前进（push）：与 MiuixDefault 逐项一致
                    if (depth <= 0f) {
                        // 进入 / 退出顶层的页：从尾部边缘整屏滑入，取整到整像素（抗锯齿边缘不闪烁）
                        translationX =
                            (rtlSign * (-depth).coerceIn(0f, 1f) * width).roundToInt().toFloat()
                        translationY = 0f
                        alpha = 1f
                        scaleX = 1f
                        scaleY = 1f
                    } else {
                        // 被覆盖的页：向 leading 侧视差 1/4 屏 + 轻微压暗
                        val cover: Float = depth.coerceIn(0f, 1f)
                        translationX = -rtlSign * cover * width * PARALLAX_FRACTION
                        translationY = 0f
                        alpha = 1f - 0.1f * cover
                        scaleX = 1f
                        scaleY = 1f
                    }
                    rotationX = 0f
                    rotationY = 0f
                    // 前进方向补回宿主那层 leading 圆角裁剪（宿主因为 handlesCornerClip = true 不再加）：
                    // 生效区间与 NavDisplayEffects.shouldClipCornersAt(Leading) 一致，即 -1 < d < 0
                    applyLeadingCornerClip(depth = depth, radiusPx = systemCornerRadius.toPx())
                    return@graphicsLayer
                }

                // 真实起手边缘优先（预测返回 / 全屏横滑都带 swipeEdge），
                // 没有手势（程序化返回、桌面上滑返回）时按布局方向
                val dir: Float = when (scope.gesture?.swipeEdge) {
                    NavSwipeEdge.Left -> 1f
                    NavSwipeEdge.Right -> -1f
                    NavSwipeEdge.None, null -> rtlSign
                }

                // p = 离场页走了多少（0→1），q = 被揭开的页露了多少（0→1）
                val p: Float = (-depth).coerceIn(0f, 1f)
                val q: Float = (1f - depth).coerceIn(0f, 1f)

                // 每帧显式重置，避免上一帧的属性残留
                translationX = 0f
                translationY = 0f
                scaleX = 1f
                scaleY = 1f
                alpha = 1f
                rotationX = 0f
                rotationY = 0f
                shape = RectangleShape
                clip = false
                if (style == BackAnimationStyle.Flip) {
                    // 透视翻转需要比默认更大的相机距离，否则边角会被拉花
                    cameraDistance = 16f * density
                }

                if (depth <= 0f) {
                    // ---------------- 离场页 ----------------
                    when (style) {
                        BackAnimationStyle.Miuix -> Unit

                        BackAnimationStyle.ChatGptFade -> {
                            // 跟手往侧面走
                            translationX = dir * width * (p * CHATGPT_SLIDE_GAIN).coerceAtMost(1f)
                            // 整页 alpha 1 → 0（0.28 ≈ 屏幕 1/3 处）：页面连同它的文字一起
                            // 溶进背景。下面那页此刻正被一块**同相位的流光**盖着
                            // （见 transformEntry 里的补背景），所以看到的是「溶进流光」，
                            // 而不是「淡到透明露出下一页的文字」。
                            alpha = 1f - easeInOut(
                                (p / CHATGPT_DISSOLVE_END).coerceIn(0f, 1f),
                            )
                        }

                        // 经典左右滑动：离场页整屏跟着手指走
                        BackAnimationStyle.SlideHorizontal,
                        BackAnimationStyle.Elastic,
                        BackAnimationStyle.Bounce,
                        BackAnimationStyle.Drawer,
                        BackAnimationStyle.IosStyle,
                        -> {
                            translationX = dir * width * p
                            if (style == BackAnimationStyle.Bounce) {
                                val s = 1f - 0.05f * p
                                scaleX = s
                                scaleY = s
                            }
                        }

                        // 滑动缩放：整屏滑出 + 轻微缩小
                        BackAnimationStyle.SlideScale -> {
                            translationX = dir * width * p
                            val s = 1f - 0.05f * p
                            scaleX = s
                            scaleY = s
                        }

                        // 上下滑动
                        BackAnimationStyle.SlideVertical -> translationY = height * p

                        // 纯淡出
                        BackAnimationStyle.Fade -> alpha = 1f - p

                        // Material 淡穿：旧页轻微放大并淡出
                        BackAnimationStyle.FadeThrough -> {
                            alpha = 1f - p
                            val s = 1f + 0.08f * p
                            scaleX = s
                            scaleY = s
                        }

                        // 缩放进 / 放大出：离场页缩小淡出
                        BackAnimationStyle.Scale -> {
                            alpha = 1f - p
                            val s = 1f - 0.2f * p
                            scaleX = s
                            scaleY = s
                        }

                        // 缩放渐隐：离场页轻微缩小淡出
                        BackAnimationStyle.ScaleFade -> {
                            alpha = 1f - p
                            val s = 1f - 0.1f * p
                            scaleX = s
                            scaleY = s
                        }

                        // 滑动 + 淡出（滑动幅度比 shared axis 更大，两者才有区分度）
                        BackAnimationStyle.SlideFade -> {
                            translationX = dir * width * 0.5f * p
                            alpha = 1f - p
                        }

                        // Material shared axis X：30% 偏移 + 交叉淡化
                        BackAnimationStyle.SharedAxisX -> {
                            translationX = dir * width * SHARED_AXIS_FRACTION * p
                            alpha = 1f - p
                        }

                        // 纵向 shared axis
                        BackAnimationStyle.SharedAxisY -> {
                            translationY = height * SHARED_AXIS_FRACTION * p
                            alpha = 1f - p
                        }

                        // shared axis Z：旧页放大淡出
                        BackAnimationStyle.SharedAxisZ -> {
                            alpha = 1f - p
                            val s = 1f + 0.1f * p
                            scaleX = s
                            scaleY = s
                        }

                        // 视差：旧页只走 30%
                        BackAnimationStyle.Parallax -> translationX = dir * width * 0.3f * p

                        // 深度缩放：旧页缩小后退 + 压暗
                        BackAnimationStyle.Depth -> {
                            val s = 1f - 0.15f * p
                            scaleX = s
                            scaleY = s
                            alpha = 1f - 0.25f * p
                        }

                        // 3D 翻转
                        BackAnimationStyle.Flip -> rotationY = dir * 90f * p

                        // 无动画：什么都不做
                        BackAnimationStyle.None -> Unit
                    }
                } else {
                    // ---------------- 被揭开的页 ----------------
                    when (style) {
                        BackAnimationStyle.Miuix -> Unit

                        // 一级页位置完全不动、不缩放：它一直躺在原地，
                        // 只由 graphicsLayer 外面那层「补背景」控制什么时候从流光里浮出来
                        BackAnimationStyle.ChatGptFade -> Unit

                        // 与离场页同向、同速：两页一起走
                        BackAnimationStyle.SlideHorizontal,
                        BackAnimationStyle.Elastic,
                        -> translationX = -dir * width * (1f - q)

                        BackAnimationStyle.Bounce -> {
                            translationX = -dir * width * (1f - q)
                            val s = 0.95f + 0.05f * q
                            scaleX = s
                            scaleY = s
                        }

                        BackAnimationStyle.SlideScale -> {
                            translationX = -dir * PARALLAX_FRACTION * width * (1f - q)
                            val s = 0.95f + 0.05f * q
                            scaleX = s
                            scaleY = s
                        }

                        BackAnimationStyle.SlideVertical -> translationY = -height * (1f - q)

                        BackAnimationStyle.Fade -> alpha = q

                        BackAnimationStyle.FadeThrough -> {
                            alpha = q
                            val s = 0.92f + 0.08f * q
                            scaleX = s
                            scaleY = s
                        }

                        BackAnimationStyle.Scale -> {
                            alpha = q
                            val s = 0.8f + 0.2f * q
                            scaleX = s
                            scaleY = s
                        }

                        BackAnimationStyle.ScaleFade -> {
                            alpha = q
                            val s = 1.1f - 0.1f * q
                            scaleX = s
                            scaleY = s
                        }

                        BackAnimationStyle.SlideFade -> {
                            translationX = -dir * width * 0.5f * (1f - q)
                            alpha = q
                        }

                        BackAnimationStyle.SharedAxisX -> {
                            translationX = -dir * width * SHARED_AXIS_FRACTION * (1f - q)
                            alpha = q
                        }

                        BackAnimationStyle.SharedAxisY -> {
                            translationY = -height * SHARED_AXIS_FRACTION * (1f - q)
                            alpha = q
                        }

                        BackAnimationStyle.SharedAxisZ -> {
                            alpha = q
                            val s = 0.8f + 0.2f * q
                            scaleX = s
                            scaleY = s
                        }

                        // 新页快速追上：整屏从 1:1 的位置归位
                        BackAnimationStyle.Parallax -> translationX = -dir * width * (1f - q)

                        // 从放大状态回到正常
                        BackAnimationStyle.Depth -> {
                            val s = 1.15f - 0.15f * q
                            scaleX = s
                            scaleY = s
                        }

                        // 抽屉：下层不动
                        BackAnimationStyle.Drawer -> Unit

                        // iOS：下层 30% 视差跟进
                        BackAnimationStyle.IosStyle -> translationX = -dir * 0.3f * width * (1f - q)

                        BackAnimationStyle.Flip -> rotationY = -dir * 90f * (1f - q)

                        BackAnimationStyle.None -> Unit
                    }
                }
            }

            if (style != BackAnimationStyle.ChatGptFade) return geometry

            /*
             * ChatGPT 渐隐的「补背景」层：画在 graphicsLayer **外面**。
             *
             * 位置很关键：放在里面就会跟着页面一起平移（只剩一条跟着走的流光带），
             * 放在外面才是屏幕坐标系里的整屏背景——正好补上离场页腾出来的那块地方。
             *
             * 只挂在被揭开的那页（depth > 0）上：它一开始就被这块不透明的流光完全盖住，
             * 等离场页完全溶进背景（0.28）之后，再按 [CHATGPT_BRIGHTEN_START] →
             * [CHATGPT_BRIGHTEN_END] 淡出，一级页就是「从流光里浮现」。
             * 顺带保证任何时刻屏幕上只有一页的文字：不会出现两页文字交叉重影。
             */
            val cover: Modifier = drawWithContent {
                drawContent()
                if (!isBackDirection(scope)) return@drawWithContent
                val depth = scope.relativeDepth
                // 离场页不需要补：它自己就是整块的，腾出的地方由下面那页补
                if (depth <= 0f) return@drawWithContent
                val reveal = (1f - depth).coerceIn(0f, 1f)
                val t = ((reveal - CHATGPT_BRIGHTEN_START) /
                    (CHATGPT_BRIGHTEN_END - CHATGPT_BRIGHTEN_START)).coerceIn(0f, 1f)
                drawSilkBackgroundCover(
                    dark = dark,
                    flowEnabled = flowEnabled,
                    alpha = 1f - easeInOut(t),
                )
            }
            return cover.then(geometry)
        }
    }
}

/** smoothstep：两端缓、中间快，压底/恢复都不突兀。 */
private fun easeInOut(t: Float): Float = t * t * (3f - 2f * t)

/** 欠阻尼弹簧：`clampOvershoot = false` 才能看到回弹（阻尼 < 1 时库要求显式声明）。 */
private fun bouncyMotion(damping: Float, stiffness: Float): NavMotion = NavMotion(
    commit = NavSettleSpec.Spring(
        dampingRatio = damping,
        stiffness = stiffness,
        clampOvershoot = false,
    ),
    cancel = NavSettleSpec.Spring(
        dampingRatio = damping,
        stiffness = stiffness,
        clampOvershoot = false,
    ),
    programmatic = NavMotion.Default.programmatic,
)

/**
 * 「无动画」的收敛参数：一帧内走完。
 *
 * 几何是恒等变换，页面本身不会移动；如果用默认弹簧，出栈要等 ~500ms 的收敛走完才卸载，
 * 看起来就是「松手后画面停住再突然消失」。压到一帧才是真正的立即切换。
 */
private fun instantMotion(): NavMotion {
    val oneFrame = NavSettleSpec.Tween(16, LinearEasing)
    return NavMotion(commit = oneFrame, cancel = oneFrame, programmatic = oneFrame)
}


/**
 * 复刻 `NavDisplayEffects(cornerClipMode = Leading)` 的裁剪区间：只在 `-1 < d < 0`（页面正在
 * 滑入 / 滑出的那一段）给 leading 侧两个角加圆角，其余深度一律不裁。
 *
 * 只画 leading 侧：进入的页只有贴近屏幕边缘的那一侧会露出背景。
 *
 * **不要按 layoutDirection 手工选左/右**：`RoundedCornerShape(topStart, topEnd, bottomEnd,
 * bottomStart)` 会在 `createOutline(size, layoutDirection, density)` 里自己按布局方向镜像
 * （graphicsLayer 的裁剪传的是节点的真实布局方向，见 Compose 的
 * `ReusableGraphicsLayerScope.updateOutline`），再手动镜像一次就反了。
 * 固定只圆 start 侧即可：LTR 下是左边、RTL 下是右边，两种方向都是 leading。
 */
private fun GraphicsLayerScope.applyLeadingCornerClip(depth: Float, radiusPx: Float) {
    val clipping: Boolean = depth < 0f && depth > -1f
    if (!clipping) {
        shape = RectangleShape
        clip = false
        return
    }
    shape = RoundedCornerShape(radiusPx, 0f, 0f, radiusPx)
    clip = true
}
