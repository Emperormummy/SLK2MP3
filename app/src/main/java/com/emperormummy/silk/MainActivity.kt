package com.emperormummy.silk

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.ui.components.LocalFlowBackgroundEnabled
import com.emperormummy.silk.ui.navigation.AppNavHost
import com.emperormummy.silk.ui.navigation.Screen
import com.emperormummy.silk.ui.navigation.rememberAppBackStack
import com.emperormummy.silk.ui.screens.DecodeScreen
import com.emperormummy.silk.ui.screens.EncodeScreen
import com.emperormummy.silk.ui.screens.LicenseScreen
import com.emperormummy.silk.ui.screens.MainScreen
import com.emperormummy.silk.ui.screens.MainTab
import com.emperormummy.silk.ui.screens.PermissionGate
import com.emperormummy.silk.ui.theme.SilkTheme
import com.emperormummy.silk.ui.vm.SettingsViewModel

/**
 * 应用入口：只负责「冷启动窗口重建 + 权限守门 + 挂载页面栈」，不承载任何业务逻辑。
 *
 * 页面转场与预测性返回全部交给 miuix 的 `NavDisplay`（见 [AppNavHost]），
 * 这里只持有页面栈本身。
 * `SilkDecoder` / `SilkEncoder` / `AboutActivity` 仍保留在清单里（兼容旧入口），
 * 应用内部不再跳转过去。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        /*
         * 荣耀 MagicOS 的「首窗口无进度」缺陷：清单里的
         * `android:enableOnBackInvokedCallback="true"` 是生效的（framework 也认），
         * 但进程内**第一个窗口**只派发 started/invoked、progress 恒 0/1；
         * 窗口 attach 并画过一帧之后重建，同一份代码立刻正常。
         *
         * androidx 的 `OnBackInvokedInput` 只在「有启用的返回处理器」时向平台注册一次
         * `OnBackAnimationCallback`，而且**不检查注册结果**，被拒之后不会重试，
         * 所以只能让窗口重来一次。`relaunchRequested` + `savedInstanceState` 双重兜底，
         * 一个进程最多重建一次；其它厂商的设备完全不受影响。
         *
         * 读取 prefs 是同步的（见 [SettingsViewModel.isForcePredictiveBackEnabled]），
         * 这里不能换成 DataStore / Flow。
         */
        val needsRelaunch = SettingsViewModel.isForcePredictiveBackEnabled(this) &&
            savedInstanceState == null &&
            !relaunchRequested &&
            isKnownBrokenRom()

        enableEdgeToEdge()
        SilkStorage.ensureDirs()

        if (needsRelaunch) {
            relaunchRequested = true
            // 关键：**不能在这里直接 recreate()**。此时还没 setContent，第一个窗口的
            // ViewRootImpl 根本没创建，ROM 眼里的「第一个窗口」仍然是重建后的这一个，
            // 于是重建等于白做。必须先让窗口真正 attach（addView）并画出一帧，
            // 重建出来的窗口才算「第二个窗口」。
            // 这里只挂一个空 ComposeView，用户只会看到一帧 windowBackground。
            setContent { }
            relaunchAfterFirstFrame()
            return
        }

        setContent {
            val dark = isSystemInDarkTheme()
            SilkTheme(darkTheme = dark) {
                RootContent(dark = dark)
            }
        }
    }

    @Composable
    private fun RootContent(dark: Boolean) {
        var granted by remember { mutableStateOf(hasStoragePermission()) }

        val permissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult(),
        ) {
            granted = hasStoragePermission()
            if (!granted) {
                Toast.makeText(this@MainActivity, "你还没有授予存储权限", Toast.LENGTH_SHORT).show()
            }
        }

        // 从系统设置页返回时自动复核权限
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            granted = hasStoragePermission()
        }

        // 少数 ROM 没有「按应用授权」的设置页，直接 launch 会抛 ActivityNotFoundException，
        // 这里回退到「所有文件访问」总列表，再失败就提示用户手动去系统设置
        val requestAllFilesAccess: () -> Unit = {
            val launched = runCatching {
                permissionLauncher.launch(allFilesAccessIntent())
            }.isSuccess
            if (!launched) {
                val fallback = runCatching {
                    permissionLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                    )
                }
                if (fallback.isFailure) {
                    Toast.makeText(
                        this@MainActivity,
                        "无法打开授权页面，请在系统设置中手动授予「所有文件访问权限」",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }

        if (!granted) {
            PermissionGate(
                dark = dark,
                onRequest = requestAllFilesAccess,
                onExit = { finish() },
            )
            return
        }

        // 在 NavDisplay 之外取：viewModel() 落在这层组合里，所以宿主仍然是 Activity
        val settings: SettingsViewModel = viewModel()
        val backStack = rememberAppBackStack()
        // 返回动画风格：状态变化只换一个转场实例，下一次绘制生效，不需要 recreate
        val backStyle by settings.backAnimationStyle.collectAsStateWithLifecycle()
        // 背景：动态流光 / 旧版极光，只影响各页 GlassScaffold 里那一层背景
        val flowBackground by settings.flowBackgroundEnabled.collectAsStateWithLifecycle()

        /*
         * 主界面当前选中的 Tab。
         *
         * 状态放在这里而不是 MainScreen 里面：进解码页 / 编码页时 MainScreen 会整个退出组合，
         * 状态提到 NavDisplay 之外才能保证「返回后还停在原来那个 Tab」。
         * 枚举是 Serializable，`rememberSaveable` 能直接存进 Bundle（进程重建也恢复）。
         */
        var tab by rememberSaveable { mutableStateOf(MainTab.Convert) }

        // 这两个 lambda 必须是稳定实例：页面内容靠它们回调，每次重组都新建会让整页失效
        val onBack: () -> Unit = remember(backStack) {
            { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
        }
        val onNavigate: (Screen) -> Unit = remember(backStack) {
            { screen -> if (backStack.lastOrNull() != screen) backStack.add(screen) }
        }

        /*
         * 切换「预测性返回」开关。
         *
         * 顺序不能换：先落盘（决定下次冷启动的初值）→ 再 recreate 让窗口按新状态重来。
         * recreate 之后紧跟 overridePendingTransition(0, 0)，否则会看到一次多余的系统转场动画。
         */
        val onForcePredictiveBackChange: (Boolean) -> Unit = remember(settings) {
            { enabled: Boolean ->
                settings.setForcePredictiveBack(enabled)
                recreateToApplyBackFlag()
            }
        }

        /*
         * 背景风格通过 CompositionLocal 下发：4 个屏幕都从 GlassScaffold 取背景，
         * 逐层传参会把它们的签名全部改一遍。
         *
         * 注意要包在 AppNavHost **外面**：ChatGPT 渐隐的转场要在补背景时用同一个开关
         * 决定画流光还是极光渐变，宿主自己也得读得到这个值（只包 content 的话它读到的是默认 true）。
         */
        CompositionLocalProvider(LocalFlowBackgroundEnabled provides flowBackground) {
            AppNavHost(
                backStack = backStack,
                modifier = Modifier.fillMaxSize(),
                style = backStyle,
            ) { screen ->
                ScreenContent(
                    screen = screen,
                    dark = dark,
                    tab = tab,
                    onTabChange = { tab = it },
                    onBack = onBack,
                    onNavigate = onNavigate,
                    settings = settings,
                    onForcePredictiveBackChange = onForcePredictiveBackChange,
                )
            }
        }
    }

    @Composable
    private fun ScreenContent(
        screen: Screen,
        dark: Boolean,
        tab: MainTab,
        onTabChange: (MainTab) -> Unit,
        onBack: () -> Unit,
        onNavigate: (Screen) -> Unit,
        settings: SettingsViewModel,
        onForcePredictiveBackChange: (Boolean) -> Unit,
    ) {
        val context = LocalContext.current
        when (screen) {
            Screen.Home -> MainScreen(
                dark = dark,
                tab = tab,
                onTabChange = onTabChange,
                onOpenDecoder = { onNavigate(Screen.Decode) },
                onOpenEncoder = { onNavigate(Screen.Encode) },
                onOpenLicense = { onNavigate(Screen.License) },
                onOpenChangelog = { openUrl(context, "https://github.com/Moieo/Silk-Decoder/releases") },
                onOpenIssues = { openUrl(context, "https://github.com/Moieo/Silk-Decoder/issues") },
                onOpenAuthor = {
                    val ok = openUrl(context, "coolmarket://u/1512829")
                    if (!ok) openUrl(context, "http://www.coolapk.com/u/1512829")
                },
                // 显式传入 Activity 作用域实例，不依赖 entry 内的 viewModel()
                settingsViewModel = settings,
                onForcePredictiveBackChange = onForcePredictiveBackChange,
            )

            Screen.Decode -> DecodeScreen(dark = dark, onBack = onBack)
            Screen.Encode -> EncodeScreen(dark = dark, onBack = onBack)
            Screen.License -> LicenseScreen(dark = dark, onBack = onBack)
        }
    }

    /**
     * 等第一个窗口真正 attach 并画出第一帧之后再重建一次。
     *
     * 两件事必须在这个窗口里发生过，重建才等价于「设置里手动开关一次」那条已知有效路径：
     * 1. 窗口 attach（`addView` → `ViewRootImpl`），否则重建出来的仍是 ROM 眼里的第一个窗口；
     * 2. 平台回调真的注册过一次（[warmup]），ROM 见过注册之后才会开始派发进度。
     *
     * `doOnPreDraw` + `post` 保证在首帧画完之后的下一个消息循环里执行。
     */
    private fun relaunchAfterFirstFrame() {
        val warmup = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        }
        onBackPressedDispatcher.addCallback(this, warmup)

        window.decorView.doOnPreDraw {
            window.decorView.post {
                warmup.remove()
                recreate()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }

    /** 重建界面以让窗口按新的「预测性返回」状态重新初始化，并去掉多余的系统转场。 */
    private fun recreateToApplyBackFlag() {
        recreate()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    /**
     * 已知「进程内**第一个窗口**拿不到手势进度、必须重建一次窗口才正常」的 ROM。
     *
     * 实测这类 ROM 上清单标志完全正确（framework 的 `isOnBackInvokedCallbackEnabled`
     * 也返回 true），但第一个窗口依然只派发 started/invoked、progress 恒 0/1。
     * 问题在 ROM 的窗口初始化路径，与标志无关，只能让窗口重来一次。
     */
    private fun isKnownBrokenRom(): Boolean {
        val candidates = listOf(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())
        return candidates.any { value ->
            value.contains("honor", ignoreCase = true) || value.contains("huawei", ignoreCase = true)
        }
    }

    /** minSdk 33 起只走「所有文件访问权限」这一条路径，无需再做版本分支。 */
    private fun hasStoragePermission(): Boolean = Environment.isExternalStorageManager()

    private fun allFilesAccessIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = "package:$packageName".toUri()
        }

    /** 打开外部链接，失败返回 false（由调用方决定后备方案）。 */
    private fun openUrl(context: android.content.Context, url: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }.isSuccess

    private companion object {
        /** 一个进程里最多自动重建一次，防止 ROM 始终报 legacy 时无限循环。 */
        var relaunchRequested: Boolean = false
    }
}
