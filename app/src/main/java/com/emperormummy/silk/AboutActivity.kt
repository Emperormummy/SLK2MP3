package com.emperormummy.silk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import com.emperormummy.silk.ui.screens.LicenseScreen
import com.emperormummy.silk.ui.theme.SilkTheme

/** 开源许可页（Compose 版），内容仍是 asset/about.html。 */
class AboutActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val dark = isSystemInDarkTheme()
            SilkTheme(darkTheme = dark) {
                LicenseScreen(dark = dark, onBack = { finish() })
            }
        }
    }
}
