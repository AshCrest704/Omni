# Omni

**全能媒体下载与转换** —— 一个基于 Miuix（HyperOS 设计语言）的 Android 工具应用。

[![CI](https://github.com/AshCrest704/Omni/actions/workflows/ci.yml/badge.svg)](https://github.com/AshCrest704/Omni/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/kotlin-2.5.0-purple.svg)](https://kotlinlang.org)
[![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc06-green.svg)](https://github.com/compose-miuix-ui/miuix)

---

## 功能

### 下载

- **15 个平台**：抖音 / 快手 / B 站 / 小红书 / 微博 / 网易云 / 头条 / 皮皮虾 / 皮皮搞笑 / 最右 / 豆包 / 即梦 / YouTube / X / Instagram
- **多产物支持**：视频主链 + 独立音轨 + 封面 + 实况动图
- **自建下载引擎**：分片并行、断点续传、智能调度（按网络类型与文件大小动态决策并发与分片数）
- **系统下载器**：可切换交给系统 `DownloadManager` 处理
- **抖音 WebView 兜底**：官方分享链解析失败时注入 WebView 捕获真实媒体地址

### 转换

- **视频**：MP4 / MKV / WebM / MOV / GIF
- **音频**：MP3 / M4A / AAC / FLAC / WAV / OGG / OPUS
- **图片**：WebP / JPG / PNG
- 按源文件类型自动过滤可选目标格式
- 视频编码优先走 `h264_mediacodec` 硬件路径

### 界面

- 全面采用 [Miuix](https://github.com/compose-miuix-ui/miuix) Glass 材质（`GlassTopAppBar` / `GlassIconButton` / `GlassNavigationBar` / `GlassNavigationRail` / `GlassDropdownPopup`）
- iOS 液态玻璃底栏（移植自 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的 Apache-2.0 实现）
- 宽屏自适应（600dp 断点切换侧边导航栏）
- 渐进式模糊顶栏、滚动才浮起的悬浮控件
- Monet 动态色彩（可选，默认关闭）
- 深色 / 浅色 / 纯黑背景

---

## 构建

### 环境要求

| 项 | 版本 |
|---|---|
| JDK | 25 |
| Gradle | 9.9.3 |
| AGP | 9.5.3 |
| Kotlin | 2.5.0 |
| Android SDK | compileSdk 37.2 / minSdk 36 / targetSdk 37 |

### 本地构建

```bash
# 单元测试
./gradlew testDebugUnitTest

# Debug APK
./gradlew assembleDebug

# Release APK（需要自备签名配置，见下）
./gradlew assembleRelease
```

> Windows 用户若使用自带的 `gradlew.bat` 遇到镜像源问题，可改用本地 Gradle 发行版。

### 签名配置

Release 构建从**仓库外**读取签名信息，密钥不会进入版本库：

```properties
# 放在项目根目录（已被 .gitignore 忽略）
storeFile=D:/path/to/your.jks
storePassword=****
keyAlias=****
keyPassword=****
```

CI 只运行单元测试，**不参与签名**。

---

## 项目结构

```
Omni/
├── app/            应用入口、导航外壳、主题装配
├── core/           数据层与基础设施
│   ├── common/     通用工具、路径、媒体命名
│   ├── network/    HTTP 客户端、抓取
│   ├── database/   Room
│   ├── datastore/  设置持久化
│   ├── downloader/ 下载引擎（分片/续传/调度）
│   ├── converter/  转换引擎（MediaCodec + FFmpeg）
│   ├── system/     设备识别、通知权限
│   └── ui/         设计系统、Glass 组件、动效
├── parser/         各平台解析器（统一 IParser 契约）
├── feature/        四个一级页面（媒体/下载/转换/设置）
└── build-logic/    构建约定
```

依赖方向单向无环：`:app → :feature → :parser → :core`

---

## 测试

```bash
./gradlew testDebugUnitTest
```

单元测试覆盖路径处理、媒体命名、下载规划、调度决策、短链判定、解析器契约、设备识别、Monet 主题下发等纯逻辑层。

> 本仓库**不含**设备/UI 自动化测试，界面行为需真机验证。

---

## 开源许可

本项目以 [Apache License 2.0](LICENSE) 发布。

### 第三方组件

完整清单（含协议与项目地址）见 [NOTICE](NOTICE)。主要组件：

| 组件 | 协议 | 用途 |
|---|---|---|
| [Miuix](https://github.com/compose-miuix-ui/miuix) | Apache-2.0 | UI 组件库 |
| [FFmpegKit](https://github.com/ffmpegkit-maintained/ffmpeg-kit) | LGPL-3.0 | 音视频转码 |
| [FFmpeg](https://ffmpeg.org) | LGPL-2.1+ | FFmpegKit 内置 |
| [AndroidX / Jetpack Compose](https://developer.android.com/jetpack) | Apache-2.0 | 基础框架 |
| [Hilt](https://dagger.dev) | Apache-2.0 | 依赖注入 |
| [OkHttp](https://square.github.io/okhttp) | Apache-2.0 | HTTP |
| [Coil](https://coil-kt.github.io/coil) | Apache-2.0 | 图片加载 |
| [Room](https://developer.android.com/jetpack/androidx/releases/room) | Apache-2.0 | 数据库 |
| [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) | Apache-2.0 | 隐藏 API 豁免 |
| [Timber](https://github.com/JakeWharton/timber) | Apache-2.0 | 日志 |

### 关于 FFmpeg（重要）

本项目使用 **LGPL 变体**的 FFmpegKit：

- 未启用 `--enable-gpl` / `--enable-nonfree`
- **不含 `libx264` / `libx265`**（GPL 传染组件）
- 因此不提供软件 H.264/H.265 编码，视频编码走平台 `MediaCodec` 硬件路径
- FFmpeg 以**独立 `.so`** 分发（`useLegacyPackaging = true`），满足 LGPL 的可替换要求
- 各组件协议全文随 APK 分发（`res/raw/license_*.txt`）

### 致谢

开发过程中参考了以下项目的设计思路与实现（**非运行时依赖**）：

- [Miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）—— 组件用法、页面结构、OS3 Foreground Blur 效果
- [Mishka](https://github.com/YuKongA/Mishka)（GPL-3.0）—— 设计参考；本项目仅借鉴交互与布局思路，未复制其 GPL 代码
- [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）—— iOS 液态玻璃底栏
- [OmniDownloader](https://github.com/baishu136/OmniDownloader)（MIT）—— 抖音 WebView 捕获方案
- Eta / Melox（GPL-3.0）—— 页面骨架参考

各项目协议以对应仓库 LICENSE 为准。完整归属说明见 [NOTICE](NOTICE)。

---

## 免责声明

本应用仅提供技术工具，**不存储、不分发任何内容**。

请仅下载你拥有权利或已获授权的内容，并遵守各平台的服务条款。因使用本应用产生的任何法律责任由使用者自行承担。

---

## 贡献

欢迎提交 Issue 与 Pull Request。

- 提交前请确保 `./gradlew testDebugUnitTest` 通过
- 涉及 UI 的改动请附真机截图
- 新增平台解析器请实现 `IParser` 契约并补充单元测试

> **关于本 README 的更新**：它只描述**功能面**，因此只在新增功能时才更新
> （例如新增一个下载平台、新增一种转换格式、新增一个功能模块）。
> 修 bug、调 UI、升级依赖、重构代码都不需要改它。
