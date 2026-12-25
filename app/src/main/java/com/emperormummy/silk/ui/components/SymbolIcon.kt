package com.emperormummy.silk.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.LocalContentColor

/**
 * `MiuixIcons.Symbol.*` 的统一样式包装（全应用 Miuix 小图标都走这里）：
 *
 * 1. **加粗**：用 `VariableSymbol` 原生可变字重 `weight` 提到至少 [SymbolWeights.Demibold]，
 *    且不会低于图标自身的 `defaultWeight`（原本已偏粗的符号不会被改细）；
 * 2. **发光**：前景清晰图标下方叠一层「同色、更粗字重、微放大 + 高斯模糊」的辉光副本
 *    （`BlurredEdgeTreatment.Unbounded` 保证模糊晕圈不被图标边界裁掉），
 *    让图标在玻璃卡片 / 流光背景上也足够醒目、不融进背景；
 * 3. **默认着色**：rc06 的 `Symbol` 不传 `tint` 时会落到纯黑，这里默认取 `LocalContentColor`。
 */
@Composable
fun MiuixSymbol(
    symbol: VariableSymbol,
    contentDescription: String?,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current,
    weight: Float = SymbolWeights.Demibold,
) {
    val effectiveWeight = weight
        .coerceAtLeast(symbol.defaultWeight)
        .coerceIn(symbol.minWeight, symbol.maxWeight)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Symbol(
            symbol = symbol,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .scale(GLOW_SCALE)
                .blur(GLOW_BLUR, edgeTreatment = BlurredEdgeTreatment.Unbounded),
            weight = (effectiveWeight + 120f).coerceAtMost(symbol.maxWeight),
            tint = tint.copy(alpha = GLOW_ALPHA),
        )
        Symbol(
            symbol = symbol,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            weight = effectiveWeight,
            tint = tint,
        )
    }
}

/**
 * 「回到顶部」专用的**中空向上箭头**（描边空心轮廓，箭头头部和箭杆内部都是通透的），
 * 并套用与 [MiuixSymbol] 相同的柔和发光效果。
 */
@Composable
fun MiuixHollowUpArrow(
    contentDescription: String?,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current,
) {
    val image = remember {
        ImageVector.Builder(
            name = "HollowUpArrow",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser()
                .parsePathString("M12 2.8 L21.2 11 H15.1 V21.2 H8.9 V11 H2.8 Z")
                .toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = image,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .scale(GLOW_SCALE)
                .blur(GLOW_BLUR, edgeTreatment = BlurredEdgeTreatment.Unbounded),
            tint = tint.copy(alpha = GLOW_ALPHA),
        )
        Icon(
            imageVector = image,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            tint = tint,
        )
    }
}

private val GLOW_BLUR = 2.dp
private const val GLOW_SCALE: Float = 1.18f
private const val GLOW_ALPHA: Float = 0.36f
