import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.TimeZone

plugins {
    id("com.android.application")
    // AGP 9 内置 Kotlin：不能再 apply kotlin-android（KGP 与 AGP 9 的新扩展不兼容），
    // 但 Compose 编译器插件仍然必须显式启用
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---------------- 依赖版本（统一在这里改） ----------------
// Compose BOM 2026.12.00 -> compose ui/foundation/runtime 1.13.1（1.13.0 的补丁版本）。
// 必须保持 1.13.x：miuix-nav 0.9.5-rc06 是按 compose 1.13.0-rc01 编译的，
// 若被 BOM 钉回旧的 1.12.x，NavController/Navigator 之外的 API（如 graphicsLayer 的
// 内部实现、Modifier.Node 生命周期）存在差异，混用会在运行期才出问题，编译期看不出来。
val composeBomVersion = "2026.12.00"
val activityComposeVersion = "1.13.1"
val lifecycleComposeVersion = "2.11.1"
// Compose Multiplatform / Miuix 版本
// rc06 是 0.9.5 系列当前最新（2026-12-10 发布）：仍是 minCompileSdk=37 /
// minCompileMinorSdk=2，compileSdk 不用动。
// 历史：beta01 → rc01 拆出 miuix-nav；rc02 → rc06 补齐了 GlassTopAppBar 的
// progressiveBlur、GlassNavigationBar 的拖动指示块、material 的 sensor 倾斜高光，
// 这些正是 Mishka 的 UI 规范（docs/ui-guidelines.md）依赖的 API。
val miuixVersion = "0.9.5-rc06"
// 纯 Java 的 LAME 移植，用来把解码出的 PCM 真正压成 MP3
val jump3rVersion = "1.0.5"

val appVersionName = "26.12"

// 自定义方法：打包日期（UTC）
fun releaseTime(): String {
    val format = SimpleDateFormat("yyyyMMdd", Locale.US)
    format.timeZone = TimeZone.getTimeZone("UTC")
    return format.format(Date())
}

android {
    namespace = "com.emperormummy.silk"
    // Miuix 0.9.5 的 AAR 元数据声明 minCompileSdk=37.2（次版本），
    // 所以 compileSdk 用 37 + compileSdkMinor 2；targetSdk 仍保持 37
    compileSdk = 37
    compileSdkMinor = 2
    // AGP 9.5 默认找 36.0.0，本机装的是 37.0.0，显式钉住，避免它去联网拉 SDK 组件
    buildToolsVersion = "37.0.0"
    ndkVersion = "28.2.13676358"

    buildFeatures {
        // 界面已全部迁移到 Compose，不再生成 DataBinding / ViewBinding 类
        compose = true
    }

    defaultConfig {
        applicationId = "com.emperormummy.silk"
        minSdk = 33
        targetSdk = 37
        versionCode = 30
        versionName = appVersionName

        externalNativeBuild {
            cmake {
                cppFlags += ""
                abiFilters += "arm64-v8a"
            }
        }

        // 只打包 arm64-v8a：libsilk.so 目前只有该 ABI，避免其他 ABI 装上去后加载失败
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    lint {
        abortOnError = true
    }

    // 1. 定义签名配置（必须在 buildTypes 之前，否则 signingConfigs.release 还是空的）
    //    签名信息从仓库外的 keystore.properties 读取（该文件已加入 .gitignore，不要提交密码）
    val keystoreProperties = Properties()
    val keystorePropertiesFile = rootProject.file("keystore.properties")
    if (keystorePropertiesFile.exists()) {
        FileInputStream(keystorePropertiesFile).use { keystoreProperties.load(it) }
    }

    signingConfigs {
        create("release") {
            storeFile = file(keystoreProperties.getProperty("storeFile", "../release-key.jks"))
            storePassword = keystoreProperties.getProperty("storePassword", "")
            keyAlias = keystoreProperties.getProperty("keyAlias", "")
            keyPassword = keystoreProperties.getProperty("keyPassword", "")

            enableV1Signing = false   // minSdk 33，v1 彻底废弃
            enableV2Signing = true    // minSdk 33
            enableV3Signing = true    // v3 是基础，必须有
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
        }
        release {
            signingConfig = signingConfigs.getByName("release")

            isMinifyEnabled = true
            isShrinkResources = true
            // JNI 入口必须保留符号，否则 decode/encode 会在 R8 后失效
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            isDebuggable = false
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.5.0"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

// 修改生成的 apk 名字，格式为 app名_版本号_打包日期.apk
// AGP 9 已移除旧的 applicationVariants API，这里用 androidComponents 处理
androidComponents {
    onVariants(selector().all()) { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("SLK2MP3_${appVersionName}_${releaseTime()}.apk")
        }
    }
}

dependencies {
    // AGP 9 的内置 Kotlin 会自动带上 kotlin-stdlib，不再需要显式声明

    implementation("androidx.core:core-ktx:1.19.1")
    // 参考 Komi Store：用官方 SplashScreen 遮住「首帧空壳、导航延后挂载」的一瞬，避免窗口闪烁或重建
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.documentfile:documentfile:1.1.0")

    // ---------------- Jetpack Compose 基础环境 ----------------
    // 用 BOM 统一 ui/foundation/runtime 的版本，避免手写版本号互相打架
    implementation(platform("androidx.compose:compose-bom:$composeBomVersion"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.activity:activity-compose:$activityComposeVersion")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:$lifecycleComposeVersion")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:$lifecycleComposeVersion")

    // ---------------- Miuix (HyperOS / MIUIX 设计语言) ----------------
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:$miuixVersion")
    // rc06 起图标并入 miuix-icons-symbol（MiuixIcons.Symbol.X + Symbol(...)），
    // 老的 miuix-icons-android（MiuixIcons.X / ImageVector）在 rc06 已不再发布。
    // 必须显式声明：miuix-ui 对它是 implementation 依赖，不会传递到编译期类路径。
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-android:$miuixVersion")
    // miuix-blur 依赖 RenderEffect / RuntimeShader，需要 minSdk 33（本项目 minSdk 已是 33）
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-squircle-android:$miuixVersion")
    // 动态流光背景用：miuix-material 提供 RuntimeShader / asBrush / isRuntimeShaderSupported
    // 的跨平台包装（底层是 android.graphics.RuntimeShader，同样要求 minSdk 33）
    implementation("top.yukonga.miuix.kmp:miuix-material-android:$miuixVersion")
    // 页面栈 / 预测性返回 / 边缘横滑：0.9.5-rc01 起从 ui 里拆出来的独立构件。
    // 它会传递引入 androidx.navigationevent 1.2.0、kotlinx-serialization-json 1.13.0、
    // jetbrains compose foundation 1.13.0-rc01；本工程不用 rememberNavBackStack
    // （那是给 @Serializable 路由用的），所以不需要额外加 serialization 插件。
    implementation("top.yukonga.miuix.kmp:miuix-nav-android:$miuixVersion")
    // 液态玻璃构件（GlassTopAppBar / GlassIconButton / GlassNavigationBar / GlassCard …）。
    // 规范里"启用模糊时顶栏透明、上滑才出模糊带"就是 GlassTopAppBar 的 progressiveBlur。
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:$miuixVersion")
    // 设置/关于页那种 "标题 + 行尾说明 + 箭头" 的行（ArrowPreference）在独立模块里，
    // miuix-ui 对它只有 implementation 依赖，不会传递到编译期。
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:$miuixVersion")

    // ---------------- 真实 MP3 编码（纯 Java 的 LAME 移植，无 native 依赖） ----------------
    implementation("de.sciss:jump3r:$jump3rVersion")

    // ---------------- 本地 JVM 单元测试（仅测试作用域，不打包进 APK） ----------------
    // 纯算法 / 缓存 / Workspace / 播放器状态机均不依赖 android.*，直接在本地 JVM 上跑 JUnit4
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
