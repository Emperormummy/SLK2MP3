package com.emperormummy.silk

import android.app.Application
import com.emperormummy.silk.core.SilkStorage

class MxApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // 读回用户上次选择的输出目录（默认 /storage/emulated/0/Silk解码器）
        SilkStorage.init(this)
    }
}
