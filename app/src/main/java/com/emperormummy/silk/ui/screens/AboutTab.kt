package com.emperormummy.silk.ui.screens

import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.emperormummy.silk.R
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.SilkArrowPreference
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode

/** 头图在这个滚动距离内淡出（官方示例也是把整块 logo 淡掉，不给它常驻占屏幕）。 */
private val HeroFadeDistance = 220.dp

/**
 * 「关于」一级页，结构照搬 miuix 官方示例的 `AboutPage.kt`：
 *
 * 1. 头图：应用图标 + **玻璃质感的名称**（`textureBlur` + `DstIn` 拿文字当遮罩，
 *    底下那张 100dp 重模糊 + 色相混合就变成"会反光的金属字"），再下面一行版本号，
 *    整块随滚动淡出并轻微缩小；
 * 2. 分组卡片：`GlassPanel` 里放 miuix 的 `ArrowPreference`，行尾用一句话点出目标，
 *    排版和示例的 "View Source → GitHub" / "License → Apache-2.0" 一致。
 *
 * 图标本身是带圆角底色的整块图（`logo.xml` 就是一整块 512×512 的圆角矩形），
 * 所以**不再套白色圆角容器**——套了只会多出一圈死白。
 *
 * 第三方许可页本身是带返回的二级页（原生 Compose 列表，仿 miuix 示例），这里只放入口。
 */
@Composable
internal fun AboutTab(
    dark: Boolean,
    backdrop: LayerBackdrop,
    inner: PaddingValues,
    scroll: ScrollState,
    onOpenLicense: () -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenIssues: () -> Unit,
    onOpenAuthor: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember(context) {
        runCatching {
            val info = context.packageManager
                .getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            "${info.versionName} (${info.longVersionCode})"
        }.getOrNull() ?: "—"
    }
    val fadePx = with(LocalDensity.current) { HeroFadeDistance.toPx() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(inner)
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // ---------------------------- 头图 ----------------------------
        // 和 miuix 示例 AboutPage 一样：在基础顶距(40dp)上再多留 52dp，
        // 图标和名称整体往中间下移，不会贴在状态栏下面。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 92.dp, bottom = 28.dp)
                .graphicsLayer {
                    // 只在绘制阶段读滚动量：滚动时不会触发重组
                    val progress = (scroll.value / fadePx).coerceIn(0f, 1f)
                    alpha = 1f - progress
                    val scale = 1f - progress * 0.05f
                    scaleX = scale
                    scaleY = scale
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = null,
                modifier = Modifier.size(88.dp),
            )
            Text(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 5.dp)
                    // 示例同款"玻璃字"：把文字当成遮罩（DstIn），
                    // 底下一层 100dp 重模糊 + 色相叠加，就成了带反光的渐变字。
                    .textureBlur(
                        backdrop = backdrop,
                        shape = RoundedCornerShape(16.dp),
                        blurRadius = 100f,
                        colors = BlurDefaults.blurColors(blendColors = heroBlend(dark)),
                        contentBlendMode = ComposeBlendMode.DstIn,
                    ),
                text = "SLK2MP3",
                color = MiuixTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
                fontSize = 35.sp,
            )
            Text(
                text = "v$version",
                modifier = Modifier.fillMaxWidth(),
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }

        // ---------------------------- 卡片一 ----------------------------
        GlassPanel(
            backdrop = backdrop,
            dark = dark,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            SilkArrowPreference(
                title = "更新日志",
                endActions = { EndHint("GitHub") },
                onClick = onOpenChangelog,
            )
            SilkArrowPreference(
                title = "问题反馈",
                summary = "GitHub Issues",
                endActions = { EndHint("GitHub") },
                onClick = onOpenIssues,
            )
            SilkArrowPreference(
                title = "作者",
                summary = "GitHub 主页",
                endActions = { EndHint("GitHub") },
                onClick = onOpenAuthor,
            )
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------- 卡片二 ----------------------------
        GlassPanel(
            backdrop = backdrop,
            dark = dark,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            SilkArrowPreference(
                title = "开源许可",
                endActions = { EndHint("MIT") },
                onClick = {
                    // 示例里这一行是"外链 + 协议名"；本项目用的是 MIT
                    runCatching {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                "https://opensource.org/license/mit".toUri(),
                            ),
                        )
                    }
                },
            )
            SilkArrowPreference(
                title = "第三方许可",
                // 示例里这一行没有行尾说明，只有箭头
                onClick = onOpenLicense,
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "把 Silk 与本地音频互相转换 · 全部在本机完成",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }

        Spacer(Modifier.height(TabBarContentInset))
    }
}

/**
 * 玻璃字的混色配方，逐字照抄示例 `AboutPage.kt` 的 `logoBlend`：
 * 深色用 ColorDodge + LinearLight + Lab，浅色用 ColorBurn 打底。
 * 其中 Lab 那条故意偏绿（`#1AF500`），它负责让字面出现冷暖过渡。
 */
private fun heroBlend(dark: Boolean): List<BlendColorEntry> = if (dark) {
    listOf(
        BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
        BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
        BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
    )
} else {
    listOf(
        BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
        BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
        BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
    )
}

/** 行尾的灰色说明文字（对应示例里 "GitHub" / "Apache-2.0" 那一档）。 */
@Composable
private fun RowScope.EndHint(text: String) {
    Text(
        text = text,
        fontSize = MiuixTheme.textStyles.body2.fontSize,
        color = MiuixTheme.colorScheme.onSurfaceVariantActions,
    )
}
