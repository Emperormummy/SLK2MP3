package com.emperormummy.silk

import android.content.Intent
import android.content.res.Configuration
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.emperormummy.silk.core.SilkStorage
import com.emperormummy.silk.MxApplication
import com.emperormummy.silk.ui.components.LocalFlowBackgroundEnabled
import com.emperormummy.silk.ui.navigation.AppNavHost
import com.emperormummy.silk.ui.navigation.Screen
import com.emperormummy.silk.ui.navigation.navigateSingleInstance
import com.emperormummy.silk.ui.navigation.rememberAppBackStack
import com.emperormummy.silk.ui.screens.DecodeScreen
import com.emperormummy.silk.ui.screens.EncodeScreen
import com.emperormummy.silk.ui.screens.LicenseScreen
import com.emperormummy.silk.ui.screens.MainScreen
import com.emperormummy.silk.ui.screens.MainTab
import com.emperormummy.silk.ui.screens.PermissionGate
import com.emperormummy.silk.ui.screens.PreviewScreen
import com.emperormummy.silk.ui.theme.SilkTheme
import com.emperormummy.silk.ui.vm.SettingsViewModel
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用入口：权限守门 + 挂载页面栈。
 *
 * 页面转场与预测性返回全部交给 miuix 的 `NavDisplay`（见 [AppNavHost]），
 * 这里只持有页面栈本身。
 * `SilkDecoder` / `SilkEncoder` / `AboutActivity` 仍保留在清单里（兼容旧入口），
 * 应用内部不再跳转过去。
 */
class MainActivity : ComponentActivity() {

    /** 真实内容是否已经组合完成：为 false 时 SplashScreen 一直盖在窗口上（与 Komi Store 相同）。 */
    private val contentPainted = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        // installSplashScreen + enableEdgeToEdge 放在 super.onCreate 之前，
        // installSplashScreen 会把主题切到 postSplashScreenTheme（AppTheme）
        val splashScreen = installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        SilkStorage.ensureDirs()

        /*
         * 荣耀 MagicOS 预测性返回「progress 恒 0」缺陷（真机已验证的结论）：
         * - 首窗口、以及系统因横竖屏 / 日夜切换而 relaunch 出来的窗口，平台只派发
         *   started/completed，progress 恒为 0；**延后到 STARTED 之后再注册回调也无效**（实测过）。
         * - 唯一确定有效的是：第一扇窗口 attach 并画完第一帧后，主动调用一次 [recreate()]。
         * - 而旋转 / 日夜切换之所以再次失效，是因为它们会销毁这扇已经修好的窗口、新建一扇坏窗口。
         *
         * 因此双管齐下：
         * 1. 这里只在「冷启动首窗口」保留一次已验证的 recreate()；
         * 2. Manifest 为 MainActivity 声明 configChanges（orientation/screenSize/uiMode 等），
         *    让旋转和日夜切换**不再销毁这扇已修好的窗口**，由 Compose 原地重组布局与主题。
         */
        val needsRelaunch = SettingsViewModel.isForcePredictiveBackEnabled(this) &&
            savedInstanceState == null &&
            !relaunchRequested &&
            isKnownBrokenRom()

        if (needsRelaunch) {
            relaunchRequested = true
            setContent { }
            relaunchAfterFirstFrame()
            return
        }

        // 正常路径（含 recreate 后的第二扇窗口）：启动屏盖到真实内容组合完成，随后立即挂载页面栈
        splashScreen.setKeepOnScreenCondition { !contentPainted.get() }

        setContent {
            val dark = isSystemInDarkTheme()
            SilkTheme(darkTheme = dark) {
                RootContent(
                    dark = dark,
                    onContentPainted = { contentPainted.set(true) },
                )
            }
        }
    }

    /**
     * Manifest 已通过 `configChanges` 接管横竖屏与日夜切换，Activity 不会重建。
     * 在这里补调一次 [enableEdgeToEdge] 刷新状态栏/导航栏图标的深浅色对比度
     * （Compose 的 `isSystemInDarkTheme` 会随 `LocalConfiguration` 自动更新主题）。
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    @Composable
    private fun RootContent(
        dark: Boolean,
        onContentPainted: () -> Unit,
    ) {
        var granted by remember { mutableStateOf(hasStoragePermission()) }

        // 首次真实内容组合完成后撤掉 SplashScreen（无延迟挂载 NavDisplay）
        SideEffect { onContentPainted() }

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
            // 单实例跳转：若目标已在栈内则 pop 回已有实例，绝不产生重复 Screen key（否则 NavDisplay 崩溃）
            { screen -> navigateSingleInstance(backStack, screen) }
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
                onOpenPreview = { onNavigate(Screen.Preview) },
                onOpenEncoder = { onNavigate(Screen.Encode) },
                onOpenLicense = { onNavigate(Screen.License) },
                onOpenChangelog = { openUrl(context, "https://github.com/Emperormummy/SLK2MP3/releases") },
                onOpenIssues = { openUrl(context, "https://github.com/Emperormummy/SLK2MP3/issues") },
                onOpenAuthor = { openUrl(context, "https://github.com/Emperormummy") },
                // 显式传入 Activity 作用域实例，不依赖 entry 内的 viewModel()
                settingsViewModel = settings,
                onForcePredictiveBackChange = onForcePredictiveBackChange,
            )

            Screen.Decode -> DecodeScreen(
                dark = dark,
                onBack = onBack,
                onOpenPreview = { uriString ->
                    // 反向入口：仅在选中项确实不同时才更新 Workspace 选中项（同 URI 不写状态、不触发全局重发），
                    // 再通过单实例导航跳回预览页（栈内已有 Preview 时 pop 回去，绝不重复入栈）。
                    val workspace = (context.applicationContext as? MxApplication)?.voiceWorkspace
                    if (workspace != null && workspace.snapshot().previewSelection != uriString) {
                        workspace.selectPreview(uriString)
                    }
                    onNavigate(Screen.Preview)
                },
            )
            Screen.Encode -> EncodeScreen(dark = dark, onBack = onBack)
            Screen.License -> LicenseScreen(dark = dark, onBack = onBack)
            Screen.Preview -> PreviewScreen(
                dark = dark,
                onBack = onBack,
                onOpenTranscode = { onNavigate(Screen.Decode) },
            )
        }
    }

    /**
     * 等第一个窗口真正 attach 并画出第一帧之后再重建一次。
     *
     * 两件必须在这个窗口里发生过的事：1. 窗口 attach（`addView` → `ViewRootImpl`）；
     * 2. 平台回调真的注册过一次（`warmup`）。`doOnPreDraw` + `post` 保证在首帧画完后的
     * 下一个消息循环里执行（与旧版实测冷启动必生效的流程完全一致）。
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

    /** 用户在设置页手动切换「预测性返回」兼容开关时重建一次界面以应用开关。 */
    private fun recreateToApplyBackFlag() {
        recreate()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    /** 已知存在「窗口不派发预测返回进度、需冷启动首帧后 recreate 一次」缺陷的 ROM（荣耀 / 华为）。 */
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
        /** 一个进程里最多自动重建一次，防止 ROM 始终报异常时无限循环。 */
        var relaunchRequested: Boolean = false
    }
}
