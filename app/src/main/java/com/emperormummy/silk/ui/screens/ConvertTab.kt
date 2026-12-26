package com.emperormummy.silk.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.emperormummy.silk.R
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.ui.components.MiuixSymbol
import com.emperormummy.silk.ui.components.GlassIconTile
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.SectionLabel
import com.emperormummy.silk.ui.components.formatTime
import com.emperormummy.silk.ui.vm.HomeViewModel
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.ConvertFile
import top.yukonga.miuix.kmp.icon.symbol.Mic
import top.yukonga.miuix.kmp.icon.symbol.SoundWave
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.ScrollState

/**
 * 「转换」一级页：品牌卡（含统计）+ 两个功能入口 + 最近一次解码。
 *
 * 这一页只负责"往哪走"，实际的解码 / 编码都是压在栈上的二级页（各自全屏）。
 * 输出目录只在这里**显示**，改目录在「设置」里。
 */
@Composable
internal fun ConvertTab(
    dark: Boolean,
    backdrop: LayerBackdrop,
    inner: PaddingValues,
    scroll: ScrollState,
    outputRoot: String,
    onOpenDecoder: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenEncoder: () -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // 每次回到这一页都重新扫一遍输出目录：解码页返回时统计和"最近解码"要是新的
    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(inner)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(26.dp))

        HeroPanel(
            backdrop = backdrop,
            dark = dark,
            decodedCount = state.decodedCount,
            encodedCount = state.encodedCount,
            outputRoot = outputRoot,
        )

        SectionLabel("功能")
        FeatureTile(
            backdrop = backdrop,
            dark = dark,
            icon = { tint ->
                MiuixSymbol(
                    symbol = MiuixIcons.Symbol.ConvertFile,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
            },
            title = "Silk解码",
            subtitle = "把.slk或.amr语音还原成可播放音频",
            onClick = onOpenDecoder,
        )
        Spacer(Modifier.height(12.dp))
        FeatureTile(
            backdrop = backdrop,
            dark = dark,
            icon = { tint ->
                MiuixSymbol(
                    symbol = MiuixIcons.Symbol.SoundWave,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
            },
            title = "Silk预览",
            subtitle = "查看波形与文件详情、试听PCM确认后再发送到转码",
            onClick = onOpenPreview,
        )
        Spacer(Modifier.height(12.dp))
        FeatureTile(
            backdrop = backdrop,
            dark = dark,
            icon = { tint ->
                MiuixSymbol(
                    symbol = MiuixIcons.Symbol.Mic,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
            },
            title = "Silk编码",
            subtitle = "把本地音频压成.slk或.amr（可选腾讯格式）",
            onClick = onOpenEncoder,
        )

        SectionLabel("最近解码")
        val latest = state.latestDecoded
        if (latest == null) {
            GlassPanel(backdrop = backdrop, dark = dark, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "还没有解码记录，点上面的「Silk 解码」开始吧",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        } else {
            LatestPanel(backdrop = backdrop, dark = dark, item = latest, onClick = onOpenDecoder)
        }

        // 底栏是浮在内容上的，最后一项要自己让出位置
        Spacer(Modifier.height(TabBarContentInset))
    }
}

@Composable
private fun HeroPanel(
    backdrop: LayerBackdrop,
    dark: Boolean,
    decodedCount: Int,
    encodedCount: Int,
    outputRoot: String,
) {
    GlassPanel(
        backdrop = backdrop,
        dark = dark,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 品牌 logo：直接使用 drawable/logo.xml（viewport 512 的矢量，自身带圆角底）
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = "SLK2MP3",
                modifier = Modifier
                    .size(54.dp)
                    // 与 logo.xml 自带的 112/512 圆角对齐，避免裁掉圆角
                    .clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = "SLK2MP3",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Silk 语音转换 · 全程离线",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
        Spacer(Modifier.height(16.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StatItem(value = decodedCount.toString(), label = "已解码")
            StatItem(value = encodedCount.toString(), label = "已编码")
            StatItem(value = "本地", label = "处理方式")
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = "输出保存在 $outputRoot/",
            fontSize = 11.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
    }
}

@Composable
private fun StatItem(value: String, label: String) {
    Column {
        Text(text = value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = label,
            fontSize = 11.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
    }
}

@Composable
private fun FeatureTile(
    backdrop: LayerBackdrop,
    dark: Boolean,
    icon: @Composable (Color) -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    GlassPanel(
        backdrop = backdrop,
        dark = dark,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassIconTile(tint = MiuixTheme.colorScheme.primary) {
                icon(MiuixTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            MiuixSymbol(
                symbol = MiuixIcons.Symbol.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

@Composable
private fun LatestPanel(
    backdrop: LayerBackdrop,
    dark: Boolean,
    item: OutputItem,
    onClick: () -> Unit,
) {
    GlassPanel(
        backdrop = backdrop,
        dark = dark,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = item.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(
                    text = "${item.sizeText} · ${formatTime(item.lastModified)}",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            MiuixSymbol(
                symbol = MiuixIcons.Symbol.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

