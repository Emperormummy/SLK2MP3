package com.emperormummy.silk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.ui.screens.EncodeScreen
import com.emperormummy.silk.ui.theme.SilkTheme

/**
 * Silk 编码页（Compose 版）。
 *
 * 音频解析（MediaExtractor/MediaCodec）、下混、重采样与 JNI 编码全部在
 * `core.SilkCodec` 中执行，本类只负责挂载 Compose 内容。
 */
class SilkEncoder : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SilkStorage.ensureDirs()

        setContent {
            val dark = isSystemInDarkTheme()
            SilkTheme(darkTheme = dark) {
                EncodeScreen(dark = dark, onBack = { finish() })
            }
        }
    }
}
