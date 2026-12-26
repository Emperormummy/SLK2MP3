package com.emperormummy.silk.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.LocalContentColor

/**
 * `MiuixIcons.Symbol.*` 的统一样式包装（全应用 Miuix 小图标都走这里）：
 *
 * 1. **加粗**：用 `VariableSymbol` 原生可变字重 `weight`（不传时默认 Demibold 500，且不低于符号自身
 *    `defaultWeight`，全应用图标粗细保持一致）；
 * 2. **发光（仅夜间 / 深色模式）**：深色模式在图标后方用一次 `drawCircle` + `radialGradient` 画柔和光晕，
 *    **不使用 `Modifier.blur`**——`blur` 会为每个图标各建一张离屏 RenderEffect 硬件层，一屏几十个图标
 *    就是几十次额外离屏合成，在中端 GPU（如 Redmi K50）上会显著掉帧；径向渐变光晕只需一次普通绘制，
 *    零离屏层、也无需重复实例化两个 `Symbol` 解码两份路径。白天 / 浅色模式不画光晕；
 * 3. **默认着色**：默认取 `LocalContentColor`。
 */
@Composable
fun MiuixSymbol(
    symbol: VariableSymbol,
    contentDescription: String?,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current,
    weight: Float? = null,
) {
    val effectiveWeight = (weight ?: maxOf(symbol.defaultWeight, SymbolWeights.Demibold))
        .coerceIn(symbol.minWeight, symbol.maxWeight)
    val glow = isSystemInDarkTheme()

    Box(
        modifier = if (glow) {
            modifier.drawBehind {
                val radius = size.minDimension * 0.78f
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to tint.copy(alpha = 0.34f),
                            0.45f to tint.copy(alpha = 0.18f),
                            1.0f to Color.Transparent,
                        ),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
            }
        } else modifier,
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            symbol = symbol,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            weight = effectiveWeight,
            tint = tint,
        )
    }
}
