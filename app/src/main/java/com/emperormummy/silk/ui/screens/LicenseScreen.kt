package com.emperormummy.silk.ui.screens

import android.content.Intent
import android.graphics.Color as AndroidColor
import androidx.core.net.toUri
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.emperormummy.silk.ui.components.MiuixSymbol
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.GlassScaffold
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back

/**
 * 第三方许可二级页：内容来自 `assets/about.html`，外面套液态玻璃容器。
 *
 * 夜间模式的处理：
 * - 关闭 WebView 的"算法强制深色"（它会自作主张反色），改为把 Compose 的深浅色
 *   作为 `data-theme` 打到 `<html>` 上，页面用 CSS 变量精确控制；
 * - 深色下正文字色被强制为纯白 `#FFFFFF`，在深色玻璃面板上清晰可读；
 * - 页面背景透明，让下面的玻璃面板透出来。
 */
@Composable
fun LicenseScreen(
    dark: Boolean,
    onBack: () -> Unit,
) {
    val darkState = rememberUpdatedState(dark)

    fun applyTheme(view: WebView) {
        val theme = if (darkState.value) "dark" else "light"
        view.evaluateJavascript(
            "document.documentElement.setAttribute('data-theme','$theme');",
            null,
        )
    }

    GlassScaffold(
        dark = dark,
        topBar = {
            SmallTopAppBar(
                // 关于页那一行叫「第三方许可」，这里跟着改，避免同一个东西两个名字
                title = "第三方许可",
                color = Color.Transparent,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        MiuixSymbol(MiuixIcons.Symbol.Back, contentDescription = "返回", modifier = Modifier.size(22.dp))
                    }
                },
            )
        },
    ) { backdrop, inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner).padding(16.dp)) {
            GlassPanel(
                backdrop = backdrop,
                dark = dark,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(2.dp),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            settings.javaScriptEnabled = true
                            settings.loadsImagesAutomatically = true
                            // 关掉自动反色，深浅色完全由页面 CSS 决定；minSdk 33 起该属性始终可用
                            settings.isAlgorithmicDarkeningAllowed = false
                            webViewClient = object : WebViewClient() {
                                @Deprecated("Deprecated in Java")
                                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                                    }
                                    return true
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    super.onPageFinished(view, url)
                                    applyTheme(view)
                                }
                            }
                            loadUrl("file:///android_asset/about.html")
                        }
                    },
                    update = { view -> applyTheme(view) },
                )
            }
        }
    }
}
