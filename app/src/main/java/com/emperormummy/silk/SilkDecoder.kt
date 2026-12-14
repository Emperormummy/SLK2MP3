package com.emperormummy.silk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.ui.screens.DecodeScreen
import com.emperormummy.silk.ui.theme.SilkTheme

/**
 * Silk 解码页（Compose 版）。
 *
 * 类名与包名保持不变，AndroidManifest 无需改动；
 * 解码逻辑已全部下沉到 `core.SilkCodec` + `ui.vm.DecodeViewModel`，Activity 只剩壳。
 */
class SilkDecoder : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SilkStorage.ensureDirs()

        setContent {
            val dark = isSystemInDarkTheme()
            SilkTheme(darkTheme = dark) {
                DecodeScreen(dark = dark, onBack = { finish() })
            }
        }
    }
}
