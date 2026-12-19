package com.emperormummy.silk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import com.emperormummy.silk.ui.screens.LicenseScreen
import com.emperormummy.silk.ui.theme.SilkTheme

/** 第三方许可页（原生 Compose 列表，仿 miuix 示例 LicensePage）。 */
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
