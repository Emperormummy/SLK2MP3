package com.emperormummy.silk.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.emperormummy.silk.ui.components.MiuixSymbol
import com.emperormummy.silk.ui.components.GlassIconTile
import com.emperormummy.silk.ui.components.GlassPanel
import com.emperormummy.silk.ui.components.GlassScaffold
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 存储权限守门页。
 *
 * 保持旧逻辑的语义（Android 11+ 需要 MANAGE_EXTERNAL_STORAGE，否则无法写入
 * `Silk解码器/` 目录），但把"拒绝就 System.exit"改成了一个可重试的玻璃卡片。
 */
@Composable
fun PermissionGate(
    dark: Boolean,
    onRequest: () -> Unit,
    onExit: () -> Unit,
) {
    GlassScaffold(dark = dark) { backdrop, inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(96.dp))

            GlassIconTile(tint = MiuixTheme.colorScheme.primary) {
                MiuixSymbol(
                    symbol = MiuixIcons.Symbol.Lock,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
            }

            Spacer(Modifier.height(18.dp))
            Text(
                text = "需要存储权限",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "解码与编码的输入输出都直接读写本地目录（Silk解码器/），因此需要「所有文件访问权限」。应用不联网，也不会收集任何信息。",
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )

            Spacer(Modifier.height(26.dp))

            GlassPanel(
                backdrop = backdrop,
                dark = dark,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onRequest,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("前往授权", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    TextButton(
                        text = "退出应用",
                        onClick = onExit,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "授权完成后回到本页会自动检测",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}
