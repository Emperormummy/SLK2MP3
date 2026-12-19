package com.emperormummy.silk.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.GlassScaffold
import com.emperormummy.silk.ui.components.overScrollVertical
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 一条第三方组件许可：名称、版本、许可类型与项目主页。
 * 布局照搬 miuix 官方示例的 `LicensePage.kt`：
 * 每张卡片里一行 `ArrowPreference`（标题 = 组件名，副标题 = "版本, 许可"），
 * 点一下打开项目主页看完整条款，不再整页塞一个 WebView 的 HTML。
 */
private class LicenseLibrary(
    val name: String,
    val version: String,
    val license: String,
    val url: String,
)

/** 与本应用实际打包 / 移植的组件保持一致（版本号和 README 的第三方许可表对齐）。 */
private val LicenseLibraries: List<LicenseLibrary> = listOf(
    LicenseLibrary(
        name = "silk-v3-decoder",
        version = "v3",
        license = "MIT",
        url = "https://github.com/kn007/silk-v3-decoder",
    ),
    LicenseLibrary(
        name = "Skype SILK SDK",
        version = "v3",
        license = "BSD-3-Clause",
        url = "https://developer.skype.com/silk",
    ),
    LicenseLibrary(
        name = "Miuix",
        version = "0.9.5-rc06",
        license = "Apache-2.0",
        url = "https://github.com/compose-miuix-ui/miuix",
    ),
    LicenseLibrary(
        name = "Mishka",
        version = "main",
        license = "Apache-2.0",
        url = "https://github.com/YuKongA/Mishka",
    ),
    LicenseLibrary(
        name = "AndroidLiquidGlass",
        version = "main",
        license = "Apache-2.0",
        url = "https://github.com/Kyant0/AndroidLiquidGlass",
    ),
    LicenseLibrary(
        name = "AndroidX / Jetpack Compose",
        version = "BOM 2026.11.01",
        license = "Apache-2.0",
        url = "https://developer.android.com/jetpack/compose",
    ),
    LicenseLibrary(
        name = "Kotlin",
        version = "2.4.21",
        license = "Apache-2.0",
        url = "https://kotlinlang.org",
    ),
    LicenseLibrary(
        name = "kotlinx.coroutines",
        version = "1.9.0",
        license = "Apache-2.0",
        url = "https://github.com/Kotlin/kotlinx.coroutines",
    ),
    LicenseLibrary(
        name = "jump3r",
        version = "1.0.5",
        license = "LGPL-2.1",
        url = "https://github.com/Sciss/jump3r",
    ),
    LicenseLibrary(
        name = "LAME",
        version = "3.98",
        license = "LGPL-2.1",
        url = "https://lame.sourceforge.io",
    ),
).sortedBy { it.name.lowercase() }

/**
 * 第三方许可二级页（原生 Compose 列表，仿 miuix 官方示例 `LicensePage.kt`）。
 *
 * - 顶部是渐进模糊的液态玻璃顶栏（与解码 / 编码页同款写法）；
 * - 正文是 LazyColumn：每个组件一张玻璃卡片 + 一行 `ArrowPreference`，
 *   副标题显示「版本, 许可」，点击用浏览器打开项目主页；
 * - 页面背景仍是全局流光，不用 WebView、也不用单独再加载一份 HTML。
 */
@Composable
fun LicenseScreen(
    dark: Boolean,
    onBack: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior()
    // 和 miuix 示例一致：列表滑过顶栏或顶部回弹时，顶栏才启用模糊
    val contentScrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > 2 ||
                scrollBehavior.state.overscrollOffset < -1f
        }
    }

    GlassScaffold(
        dark = dark,
        topBar = { pageBackdrop ->
            GlassTopAppBar(
                title = "第三方许可",
                backdrop = pageBackdrop,
                isContentScrolled = contentScrolled,
                scrollBehavior = scrollBehavior,
                progressiveBlur = true,
                expandable = false,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Back.toImageVector(),
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { backdrop, inner ->
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // 官方顺序：scrollEndHaptic → overScrollVertical（把回弹写回 state）
                // → nestedScroll（顶栏折叠/浮起） → 列表
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = inner.calculateStartPadding(layoutDirection) + 12.dp,
                end = inner.calculateEndPadding(layoutDirection) + 12.dp,
                top = inner.calculateTopPadding() + 8.dp,
                bottom = inner.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(LicenseLibraries, key = { it.name }) { library ->
                GlassPanel(
                    backdrop = backdrop,
                    dark = dark,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    ArrowPreference(
                        title = library.name,
                        summary = "${library.version}, ${library.license}",
                        onClick = {
                            runCatching { uriHandler.openUri(library.url) }
                        },
                    )
                }
            }
        }
    }
}
