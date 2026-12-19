package com.emperormummy.silk.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.emperormummy.silk.R
import top.yukonga.miuix.kmp.nav.runtime.NavChange
import top.yukonga.miuix.kmp.nav.transition.NavRole
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 3D 翻转返回（[BackAnimationStyle.Flip]）的苦力怕彩蛋。
 *
 * 翻转时两页各自绕 Y 轴转开，露出来的那圈「空白背景」本来是纯色（NavDisplay 的
 * backdropColor）。这里把那一层接管过来：先铺同色底（保证非返回状态与原来像素一致），
 * 再在这一层背后摆满大小不一、朝向各异的苦力怕脸 —— 页面翻转露出哪儿，哪儿就蹦出苦力怕。
 *
 * 关键实现点：
 * 1. **背景必须画在 NavDisplay 外面**：页面旋转后露出的空隙是 NavDisplay 内部 backdrop 的
 *    位置，只有把 backdrop 让出来（Flip 时传 Color.Unspecified）并在外层 Box 里先画，
 *    苦力怕才会"在页面背后"，而不是贴在旋转的页面上跟着一起歪。
 * 2. **不进重组、只触发重绘**：进度从 [FlipBackProbe.reveal] 读，里面读的都是
 *    NavTransitionScope 的延迟值（`presentation.animatedTop` 这个 snapshot state）。
 *    在 `drawBehind` 里读取会被自动登记为绘制依赖，每帧只失效绘制、不重组整棵树。
 * 3. **弹出**：每张脸有随机延迟和很短的弹出时长；整体延迟到翻转后半段
 *    （0.30~0.64 进度）才开始出现，否则页面还没转开就弹完了，会被翻过去的
 *    页面挡住看不到。用 easeOutBack 从 0 快速放大并略微过冲，出现"啪地弹出来"的感觉。
 */

/** 翻转返回进度观察器：记录各 entry 的 [NavTransitionScope]，在绘制阶段读实时进度。 */
internal class FlipBackProbe {
    private val scopes = ArrayList<NavTransitionScope>(4)

    /** 组合期调用（`transformEntry` 里），按实例去重，只留最近几个。 */
    fun record(scope: NavTransitionScope) {
        if (scopes.none { it === scope }) {
            scopes.add(scope)
            if (scopes.size > 8) scopes.removeAt(0)
        }
    }

    /**
     * 当前返回进度：0 = 静止，1 = 完全翻走。
     *
     * **只能在绘制阶段调用**（这里读 `isRunning` / `role` / `relativeDepth`，全是延迟值）：
     * - 只在 `isRunning` 且方向为返回时计入，动画结束后自然归 0，不会残留；
     * - 离场页（Outgoing）depth = -p → 进度 p = -depth；
     * - 被揭开的页（Covered）depth = 1 - p → 进度 p = 1 - depth。
     *   两种都取，谁大用谁，手势/松手收敛过程无缝衔接。
     */
    fun reveal(): Float {
        var progress = 0f
        for (i in scopes.indices) {
            val scope = scopes[i]
            if (!scope.isRunning) continue
            if (!isBackDirection(scope)) continue
            val p = when (scope.role) {
                NavRole.Outgoing -> -scope.relativeDepth
                NavRole.Covered -> 1f - scope.relativeDepth
                else -> continue
            }
            if (p > progress) progress = p
        }
        return progress.coerceIn(0f, 1f)
    }
}

/** 一张苦力怕脸：归一化位置、dp 尺寸、旋转角、弹出延迟与弹出时长。 */
private class CreeperFace(
    val x: Float,
    val y: Float,
    val sizeDp: Float,
    val angle: Float,
    val delay: Float,
    val popSpan: Float,
)

/** 固定种子，每次进页面布局一样；7×11 抖动网格把全屏铺得非常密，避免随手撒点堆在一起。 */
private fun buildCreeperFaces(): List<CreeperFace> {
    val rnd = Random(0x0C4EE9E)
    val cols = 7
    val rows = 11
    val faces = ArrayList<CreeperFace>(cols * rows)
    for (row in 0 until rows) {
        for (col in 0 until cols) {
            val x = (col + 0.5f + (rnd.nextFloat() - 0.5f) * 0.45f) / cols
            val y = (row + 0.5f + (rnd.nextFloat() - 0.5f) * 0.45f) / rows
            // 26~80dp：尺寸有大有小，密铺时相邻格子自然会叠一点
            val sizeDp = 26f + rnd.nextFloat() * 54f
            // 方向：一半是 90° 的整数倍（正/倒/横躺），另一半是完全随机的角度
            val angle = if (rnd.nextFloat() < 0.5f) {
                rnd.nextInt(4) * 90f
            } else {
                rnd.nextFloat() * 360f
            }
            // 晚点再弹：等页面翻开到后半段再出现，不会被页面挡住
            val delay = 0.30f + rnd.nextFloat() * 0.34f
            val popSpan = 0.10f + rnd.nextFloat() * 0.07f
            faces.add(CreeperFace(x, y, sizeDp, angle, delay, popSpan))
        }
    }
    // 按延迟排序：早出现的先画，后面的压在上面，层次稳定
    return faces.sortedBy { it.delay }
}

/** easeOutBack：0→1 快速放大并略微过冲（末段回弹到位），就是"弹出来"的手感。 */
private fun easeOutBack(t: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val u = t - 1f
    return 1f + c3 * u * u * u + c1 * u * u
}

/**
 * 翻转返回时的背景层（含苦力怕彩蛋）。
 *
 * 平时只铺一层纯色底，完全等价于原来的 `NavDisplayEffects.backdropColor`；
 * 只有 Flip 返回进行中（[FlipBackProbe.reveal] > 0）才把苦力怕按进度弹出来。
 */
@Composable
internal fun FlipCreeperLayer(
    probe: FlipBackProbe,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val creeper: ImageBitmap = ImageBitmap.imageResource(R.drawable.creeper_face)
    val baseColor = if (dark) AURORA_TOP_DARK else AURORA_TOP_LIGHT
    val faces = remember { buildCreeperFaces() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                // 与 NavDisplay 原来的 backdropColor 同色，静止时页面盖满看不出差别
                drawRect(baseColor)

                val reveal = probe.reveal()
                if (reveal <= 0.001f) return@drawBehind

                val density = this.density
                for (face in faces) {
                    val t = ((reveal - face.delay) / face.popSpan).coerceIn(0f, 1f)
                    if (t <= 0f) continue
                    val side = face.sizeDp * density * easeOutBack(t)
                    if (side < 1f) continue
                    val centerX = face.x * size.width
                    val centerY = face.y * size.height
                    val half = side / 2f
                    val sidePx = side.roundToInt().coerceAtLeast(1)
                    rotate(degrees = face.angle, pivot = Offset(centerX, centerY)) {
                        drawImage(
                            image = creeper,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(creeper.width, creeper.height),
                            dstOffset = IntOffset(
                                (centerX - half).roundToInt(),
                                (centerY - half).roundToInt(),
                            ),
                            dstSize = IntSize(sidePx, sidePx),
                            // 像素画放大必须最近邻，默认双线性会把苦力怕糊成一团
                            filterQuality = FilterQuality.None,
                        )
                    }
                }
            }
    )
}
