package com.emperormummy.silk.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.LocalContentColor

/**
 * `MiuixIcons.Symbol.*` 的默认着色包装。
 *
 * rc06 的 `MiuixSymbol(...)` 在**不传 tint** 时用的是符号自带的默认色，没有默认色的就落到
 * `Color.Black`——夜间模式下顶栏按钮、底栏图标因此全成了黑色（而不是 `onSurface`）。
 * 这里统一把默认值改成 Miuix 的 `LocalContentColor`，跟 Text 共用同一套内容色，
 * 调用方只在需要强调（主色、危险色）时才显式传 tint。
 */
@Composable
fun MiuixSymbol(
    symbol: VariableSymbol,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    Symbol(
        symbol = symbol,
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint,
    )
}
