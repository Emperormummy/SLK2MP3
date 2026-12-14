package com.emperormummy.silk.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.overScrollVertical as miuixOverScrollVertical

/**
 * 把 Miuix 的弹性拖拽偏移喂给 [ScrollBehavior]。
 *
 * `GlassTopAppBar` 判断"内容是否已经压到顶栏下面"时读的是
 * `state.overscrollOffset`（顶部回弹也算压在栏下），所以必须由这里把
 * `overScrollVertical` 的偏移写回去，否则顶部回弹时顶栏的模糊带不会亮。
 * 规范里"列表接入 `overScrollVertical` 和顶栏 nested scroll"就是这一步。
 */
@Composable
fun Modifier.overScrollVertical(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    val onOffsetChanged: (Float) -> Unit = remember(state) {
        { state.overscrollOffset = it }
    }
    return this.miuixOverScrollVertical(onOffsetChanged = onOffsetChanged)
}
