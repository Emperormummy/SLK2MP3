package com.emperormummy.silk.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * 全局主题：基于 Miuix（HyperOS 设计语言）的亮/暗配色。
 *
 * 只做一件事——把 Miuix 的 ColorScheme 交给 [MiuixTheme]，
 * 后续所有 UI 都通过 `MiuixTheme.colorScheme` 取色，保证与系统视觉一致。
 */
@Composable
fun SilkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = Color(0xFF3482FF),
            onPrimary = Color.White,
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF3482FF),
            onPrimary = Color.White,
        )
    }
    MiuixTheme(colors = colors, content = content)
}
