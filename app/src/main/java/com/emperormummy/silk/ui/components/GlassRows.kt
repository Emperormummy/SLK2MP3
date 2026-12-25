package com.emperormummy.silk.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 玻璃面板里的通用行：导航行 / 开关行 / 分隔线。
 *
 * 设置页和关于页都要用，所以从原来的首页里抽出来放在这里，
 * 视觉（左图标 20dp、行高 14dp 竖内边距、11sp 副标题）保持不变。
 */

/** 可点击的导航行：左边图标，中间标题 + 副标题，右边 chevron。 */
@Composable
fun NavRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 15.sp)
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        MiuixSymbol(
            symbol = MiuixIcons.Symbol.ChevronForward,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onBackgroundVariant,
        )
    }
}

/** 开关行：整行可点，右侧放 miuix 的 Switch。 */
@Composable
fun SwitchRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 整行可点，不用非得戳中开关
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 15.sp)
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 面板内分隔线：左侧留出图标宽度，和 miuix 列表的缩进一致。 */
@Composable
fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 52.dp),
        color = MiuixTheme.colorScheme.dividerLine,
    )
}

/**
 * `ArrowPreference` 的等效替代：布局与参数与 Miuix `ArrowPreference` 一致（内部同为 `BasicComponent`），
 * 但把行尾内置的 `Next` 细箭头（原生固定 `SymbolWeights.Light` 250 字重、看不清）换成
 * 统一的加粗发光 [MiuixSymbol] 版本。
 */
@Composable
fun SilkArrowPreference(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    endActions: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val arrowColor = if (enabled) {
        MiuixTheme.colorScheme.onSurfaceVariantActions
    } else {
        MiuixTheme.colorScheme.disabledOnSecondaryVariant
    }
    val layoutDirection = LocalLayoutDirection.current

    BasicComponent(
        modifier = modifier,
        title = title,
        summary = summary,
        endActions = {
            if (endActions != null) {
                Row(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .align(Alignment.CenterVertically)
                        .weight(1f, fill = false),
                ) {
                    endActions()
                }
            }
            MiuixSymbol(
                symbol = MiuixIcons.Symbol.Next,
                contentDescription = null,
                modifier = Modifier
                    .size(16.dp)
                    .align(Alignment.CenterVertically)
                    .graphicsLayer { if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f },
                tint = arrowColor,
            )
        },
        onClick = onClick,
        enabled = enabled,
    )
}
