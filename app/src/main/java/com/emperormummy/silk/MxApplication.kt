package com.emperormummy.silk

import android.app.Application
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.preview.VoiceWorkspace

class MxApplication : Application() {

    /**
     * 语音预览页与 Silk 解码页共享的**单一数据源**（进程级单例）。
     * 挂在 Application 上：导航返回栈切换、Activity 因非 configChanges 因素重建时队列与预览选择都不丢。
     */
    val voiceWorkspace: VoiceWorkspace = VoiceWorkspace()

    override fun onCreate() {
        super.onCreate()
        // 读回用户上次选择的输出目录（默认 /storage/emulated/0/SLK2MP3）
        SilkStorage.init(this)
    }
}
