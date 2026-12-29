<div align="center">

<img src="logo.svg" alt="Logo" width="80" height="80">

# SLK2MP3

**把微信 / QQ 的 `.slk` 语音还原成能播的音频，也能反过来把本地音频压成 Silk。全程离线。**

![Android](https://img.shields.io/badge/Android-13%2B%20(API%2033)-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.1-4285F4?logo=jetpackcompose&logoColor=white)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc06-FF6900)
![License](https://img.shields.io/badge/License-MIT-yellow)
![ABI](https://img.shields.io/badge/ABI-arm64--v8a-informational)

</div>

> An Android app that converts Silk voice clips (`.slk` / `.amr`, the format used by WeChat & QQ) to WAV / MP3 — and back. Batch queue, fully offline, no network permission. The UI is built with [Miuix](https://github.com/compose-miuix-ui/miuix) (HyperOS design language) and ships an iOS‑26‑style liquid glass floating tab bar plus a live flowing‑light background.

<!-- 截图：把图片放到 docs/screenshots/ 之后，把下面这段的注释去掉即可
<p align="center">
  <img src="docs/screenshots/1.png" width="30%">&nbsp;
  <img src="docs/screenshots/2.png" width="30%">&nbsp;
  <img src="docs/screenshots/3.png" width="30%">
</p>
-->

---

## 目录

- [功能](#功能)
- [下载与安装](#下载与安装)
- [使用](#使用)
- [输出目录](#输出目录)
- [技术栈](#技术栈)
- [项目结构](#项目结构)
- [从源码构建](#从源码构建)
- [权限与隐私](#权限与隐私)
- [已知限制](#已知限制)
- [第三方组件与许可](#第三方组件与许可)
- [致谢](#致谢)

---

## 功能

### 语音预览：Silk预览（波形 · 试听 · 详情 · 发送到转码）

- 首页「转换」Tab → **Silk预览**：主从式文件列表（仅选中文件解码）+ 波形包络 + 录音机式播放/拖动 seek + 可折叠文件详情（含魔数、包数、缓存状态等调试信息）
- 预览直接用解码后的 16-bit / 24kHz 单声道 PCM 写入 `AudioTrack`，PCM 与波形缓存隔离存放在 `cacheDir/preview_pcm/` 与 `cacheDir/waveform/`（带 sidecar 与 LRU 上限），预览失败不影响转码
- 与「Silk 解码」页共享单一数据源 `VoiceWorkspace`：「发送到转码」幂等入队并跳转确认（不自动转码），转码页可一键跳回预览；支持批量多选与全选（单批上限 200）
- 格式边界：仅解码 SILK v3（含 `0x02` 腾讯前缀；后缀为 `.amr` 但内容是 SILK 的文件同样可解）。标准 `AMR-NB` / `AMR-WB`（`#!AMR` 头）现有解码器不支持，只展示帧解析详情并标记「不可解码」

### 解码：Silk → 可播放音频

| 输入 | 输出 | 说明 |
|---|---|---|
| `.slk` / `.amr` 等带 Silk 流的文件 | **WAV** | 零损失：native 解出的 PCM 直接封 44 字节 WAV 头，一个采样都不改 |
| 同上 | **MP3** | 用 LAME 重新压缩，取该采样率允许的最高 CBR（24 kHz 语音源为 160 kbps），体积小、任何播放器都能放 |

### 编码：本地音频 → Silk

任意能被系统 `MediaExtractor` 解析的音频（mp3 / m4a / aac / flac / ogg / opus / wav …）→ `.slk` 或 `.amr`。

- 采样率：8 / 12 / 16 / 24 / 48 kHz
- 码率：10 / 15 / 20 / 25 / 30 / 40 kbps
- 「腾讯格式」开关：对齐微信 / QQ 实际使用的封装
- `.slk` 与 `.amr` 的**文件字节完全相同**，只是后缀不同（部分播放器 / 语音识别工具只认 `.amr`）

### 批量与结果

- 支持**多选文件**、**整个文件夹**入队，逐个转换，队列里每项独立显示状态、阶段与进度
- 单个文件失败不影响其它项，失败原因直接显示在行内
- 转换完成后可一键调起系统播放器或分享给别的 App（`FileProvider`）
- 「最近」卡片记录上一次的产物，点一下直接打开

### 界面

- Miuix（HyperOS / MIUIX 设计语言）：玻璃顶栏上滑渐进模糊（`progressiveBlur`）、连续圆角、语义色
- **iOS 26 风格液态玻璃悬浮底栏**：按住放大、左右拖动切换、珠子覆盖到哪一项哪一项才变色，带折射 / 色散 / 果冻挤压 —— 逐行移植自 [Mishka](https://github.com/YuKongA/Mishka)（Apache‑2.0）
- **动态流光背景**：AGSL `RuntimeShader` 实现的四团柔光缓慢漂移，可在设置里关闭
- 设置里可选 **21 种预测性返回动画**，并内置了针对部分 ROM（如 MagicOS）预测性返回不跟手的兼容处理（冷启动首帧后重建一次窗口，并用 `configChanges` 避免横竖屏与日夜切换重建窗口，可在设置里切换）

---

## 下载与安装

到 [Releases](../../releases) 下载最新的 `SLK2MP3_<版本>_<日期>.apk`。

- **Android 13（API 33）及以上**，仅 **arm64-v8a**
- 首次进入会申请「所有文件访问」权限（`MANAGE_EXTERNAL_STORAGE`）：需要读写你指定的输出目录，仅用于本地文件读写
- 应用**没有网络权限**，不会上传任何音频

> 32 位 / 非 arm64 设备装上去会因为缺少 `libsilk.so` 而无法解码。

---

## 使用

1. 打开 App → 首页选 **Silk 解码**、**Silk预览** 或 **Silk 编码**（从 Silk预览「发送当前到转码」会把文件幂等送入解码队列并跳转过去，确认后点开始）
2. 选文件：点「添加文件」可多选，或「选择整个文件夹」整批入队
3. 点顶部主按钮开始转换；完成后在结果区点条目即可播放 / 分享，产物同时写入下面的输出目录

---

## 输出目录

默认根目录 `内部存储/SLK2MP3`，解码产物进 `解码/`，编码产物进 `编码/`：

```
/storage/emulated/0/SLK2MP3/
├── 解码/   ← .wav / .mp3
└── 编码/   ← .slk / .amr
```

在「设置 → 输出目录」里可以通过系统文件选择器换到任意本机文件夹（用 SAF 解析成真实路径后记住，重启仍生效），想让产物进媒体库也可以选 `Music/` 之类的目录。

---

## 技术栈

| 层 | 选型 |
|---|---|
| 语言 / 构建 | Kotlin 2.5.0、AGP 9.5.3、Gradle 9.9.3、Java 21 |
| UI | Jetpack Compose（BOM 2026.12.00 ≈ Compose 1.13.1），单 Activity + `NavDisplay` |
| 设计系统 | [Miuix](https://github.com/compose-miuix-ui/miuix) 0.9.5-rc06（`miuix-ui` / `glass` / `blur` / `material` / `nav` / `squircle` / `icons-symbol` / `preference`） |
| 液态玻璃 | `miuix-blur` 的 `LayerBackdrop` + `drawBackdrop`（AGSL 折射 `Lens`、`vibrancy`、边缘高光） |
| Silk 编解码 | native `libsilk.so`：Skype SILK SDK + JNI 绑定，CMake 现场编译，仅 arm64-v8a |
| MP3 编码 | [jump3r](https://github.com/Sciss/jump3r)（LAME 3.98 的纯 Java 移植），不依赖设备上的 MP3 编码器 |
| 编码方向的输入解码 | 系统 `MediaExtractor` + `MediaCodec` |
| 并发 | kotlinx.coroutines（`Dispatchers.IO`，阶段边界响应取消、临时文件必清） |

为什么 MP3 不用 `MediaCodec`：Android 的强制编码器清单里没有 MP3，`audio/mpeg` 编码器只在极少数机型上存在，依赖它会在多数设备上直接失败。

---

## 项目结构

```
app/src/main/
├── java/com/emperormummy/silk/
│   ├── MainActivity.kt / MxApplication.kt      # 单 Activity 入口
│   ├── SilkDecoder.kt / SilkEncoder.kt         # 两个编解码页的宿主
│   ├── core/                                   # 业务层，与 UI 无关
│   │   ├── SilkCodec.kt                        # 唯一编解码入口（JNI + MediaCodec）
│   │   ├── Mp3Encoder.kt                       # jump3r / LAME 封装
│   │   ├── WavWriter.kt                        # PCM → WAV
│   │   ├── SilkStorage.kt                      # 输出目录与产物描述
│   │   └── SilkModels.kt                       # 格式枚举、队列项、结果类型
│   ├── ui/
│   │   ├── components/                         # 玻璃材质与底栏
│   │   │   ├── IosLiquidGlassNavigationBar.kt  # 液态玻璃底栏（移植自 Mishka）
│   │   │   ├── FlowLightBackground.kt          # AGSL 流光背景
│   │   │   ├── Glass.kt                        # GlassScaffold / GlassPanel
│   │   │   ├── animation/                      # 阻尼拖动、按压高光
│   │   │   └── liquid/                         # Lens / Vibrancy / InnerShadow / CombinedBackdrop
│   │   ├── navigation/                         # NavDisplay 与 21 种返回动画
│   │   ├── screens/                            # 转换 / 编解码 / 设置 / 关于 / 许可
│   │   ├── theme/                              # Miuix 主题与动态取色
│   │   └── vm/                                 # ViewModel
│   └── ...
├── cpp/
│   ├── bind/             # JNI: Java_com_xmoieo_silk_SilkCoder_{decode,encode}
│   ├── src/ interface/   # Skype SILK SDK 与 silk-v3-decoder
│   └── jni_include/      # 各平台 JNI 头
├── assets/about.html     # 内置的第三方许可页
└── res/
```

---

## 从源码构建

环境要求：

- JDK **21**
- Android SDK：`compileSdk 37`（minor 2）、`buildToolsVersion 37.0.0`、`targetSdk 37`
- NDK **28.2.13676358**、CMake **4.5.0**（`libsilk.so` 现场编译，仓库里没有预编译 `.so`）

```bash
# 1. 指向本机 SDK（该文件不入库）
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# 2. 编译
./gradlew :app:assembleDebug        # 调试包
./gradlew :app:assembleRelease      # 发布包（需要签名配置，见下）
./gradlew :app:lintDebug            # 跑 lint
```

发布包的签名从仓库外的 `keystore.properties` 读取（不入库，`keystore.properties.example` 是模板）：

```properties
storeFile=../release-key.jks
storePassword=******
keyAlias=******
keyPassword=******
```

产物命名规则：`SLK2MP3_<versionName>_<yyyyMMdd>.apk`（日期取打包当天 UTC）。

---

## 权限与隐私

| 权限 | 用途 |
|---|---|
| `MANAGE_EXTERNAL_STORAGE` | 读写用户选定的输出目录（Android 13 起 `READ/WRITE_EXTERNAL_STORAGE` 已失效，只能走这个） |

- **没有 `INTERNET` 权限**，应用无法联网，也就不可能上传音频
- 转换全在本机完成：Silk 解码 / 编码走 `libsilk.so`，MP3 走纯 Java 的 LAME 移植
- 不收集设备信息，不接入任何统计或广告 SDK

---

## 已知限制

- **仅 arm64-v8a**：`libsilk.so` 目前只编这一个 ABI
- **Android 13+**：液态玻璃依赖 `RuntimeShader` / `RenderEffect`，`minSdk` 定为 33
- **解码 MP3 码率不可选**：按源采样率取该采样率允许的最高 CBR（避免语音被二次压坏）
- **不含 FFmpeg**：早期版本曾以内置 ffmpeg 兜底，现已移除，发行包里没有任何 FFmpeg 二进制
- 编码输入依赖系统 `MediaExtractor`，某个容器能不能解取决于机型的解码器支持

---

## 第三方组件与许可

本应用以 **MIT** 许可发布，基于 [Moieo/Silk-Decoder](https://github.com/Moieo/Silk-Decoder) 修改而来。

| 组件 | 许可 | 用途 |
|---|---|---|
| [silk-v3-decoder](https://github.com/kn007/silk-v3-decoder) | MIT | `libsilk.so` 的解码 / 编码实现与 JNI 层 |
| [Skype SILK SDK](https://developer.skype.com/silk) | BSD-3-Clause | 内嵌于上者的 SILK 编解码核心 |
| [Miuix](https://github.com/compose-miuix-ui/miuix) | Apache-2.0 | HyperOS 设计语言组件、模糊、连续圆角、图标 |
| [Mishka](https://github.com/YuKongA/Mishka) | Apache-2.0 | iOS 液态玻璃底栏与交互的移植来源 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | Apache-2.0 | 上者中 Lens / Vibrancy / InnerShadow / 阻尼拖动的原始实现 |
| AndroidX / Jetpack Compose | Apache-2.0 | UI 基础设施 |
| Kotlin & kotlinx.coroutines | Apache-2.0 | 语言运行时与协程 |
| [jump3r](https://github.com/Sciss/jump3r)（LAME 移植） | LGPL-2.1 | MP3 编码 |

应用内「关于 → 第三方许可」里有完整许可全文。

---

## 致谢

- [Moieo/Silk-Decoder](https://github.com/Moieo/Silk-Decoder)：本项目的起点
- [kn007/silk-v3-decoder](https://github.com/kn007/silk-v3-decoder)：Silk 编解码能力
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) 与 [YuKongA/Mishka](https://github.com/YuKongA/Mishka)：界面与液态玻璃的参照实现
- [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)：液态玻璃的着色器思路