// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
//
// 取自 Mishka（https://github.com/YuKongA/Mishka）`ui/component/liquid/`，
// 原作者标注 Apache-2.0（改编自 Kyant0/AndroidLiquidGlass）。

package com.emperormummy.silk.ui.components.liquid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.BackdropEffectScope
import top.yukonga.miuix.kmp.blur.colorControls

/**
 * 轻量 vibrancy：只提饱和度，让透出的背景更鲜亮。
 *
 * iOS 的玻璃不是"灰蒙蒙"的，背后颜色会变得比原图更浓一点，靠的就是这一层。
 * `BackdropEffectScope` 上再叠 `blur` 才是完整的毛玻璃。
 */
fun BackdropEffectScope.vibrancy() {
    colorControls(
        brightness = 0f,
        contrast = 1f,
        saturation = 1.5f,
    )
}

/**
 * 依次绘制 [first] 与 [second] 的组合 [Backdrop]。
 *
 * 用途：底栏里的"玻璃珠子"要同时采样**页面背景**和**底栏自己的图标文字**，
 * 才能做出"珠子压在图标上、把图标放大折射"的效果。把两层合成为一个 Backdrop 后，
 * 透镜着色器只需采样一次。
 */
@Stable
class CombinedBackdrop(
    val first: Backdrop,
    val second: Backdrop,
) : Backdrop {

    override val isCoordinatesDependent: Boolean =
        first.isCoordinatesDependent || second.isCoordinatesDependent

    override val offsetResidualX: Float get() = first.offsetResidualX
    override val offsetResidualY: Float get() = first.offsetResidualY

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        with(first) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        with(second) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
    }
}

@Composable
fun rememberCombinedBackdrop(first: Backdrop, second: Backdrop): Backdrop =
    remember(first, second) { CombinedBackdrop(first, second) }
