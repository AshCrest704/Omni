<div align="center">

# Omni

**下载想保存的，转换成想要的。**

一个面向 Android 16+ 的媒体下载与文件转换工具：粘贴分享链接，挑出作品里的视频、音频、图集与实况；下载到本地后，还能在应用内转换成需要的格式。

[![Android CI](https://github.com/AshCrest704/Omni/actions/workflows/ci.yml/badge.svg)](https://github.com/AshCrest704/Omni/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-16%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.9.4-02303A?logo=gradle&logoColor=white)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc06-4F6BED)

[下载 APK](https://github.com/AshCrest704/Omni/releases) · [功能](#你能用它做什么) · [快速开始](#快速开始) · [转换格式](#4-转换成什么) · [已知限制](#需要知道的事)

</div>

---

## 你能用它做什么

### 1. 从分享链接下载作品

把支持平台的分享链接粘贴进 Omni，它会解析出作品里的可下载内容，让你自己挑：

- 视频、音频、封面、图集、实况动图
- 一个链接里有多个内容时，按需勾选，不必全部下载
- B 站等 DASH 平台的视频轨与音频轨会分别列出、分别保存

不需要登录平台账号，也不需要 Root。

**支持 15 个平台：**

| 平台 | 可下载内容 |
|---|---|
| 抖音 | 视频、图集、实况动图；官方分享短链直接可用 |
| 快手 | 视频、图集 |
| 哔哩哔哩 | 视频轨、音频轨（分离保存） |
| 小红书 | 笔记视频、图片 |
| 微博 | 视频 |
| 网易云音乐 | 歌曲音频 |
| 今日头条 / 皮皮虾 / 皮皮搞笑 / 最右 | 视频 |
| 豆包 / 即梦 | AI 生成内容 |
| YouTube / X / Instagram | 视频、音频或图片 |

### 2. 把本地文件转换成别的格式

选一个本地文件，Omni 只列出它**真正能转成**的目标格式，不会给你无意义的选项。

转换在不重编码时走容器重封装（秒级、画质无损）；需要重编码时优先使用手机硬件编码器。

### 3. 下载管理

- **两种下载器**：Omni 下载器（分片、断点续传、后台通知）或系统下载器
- **智能调度**：按网络与文件大小自动决定并发数与分片数
- **多任务并行**：可手动指定并发数，最多 16 分片
- **断点续传**：中断后接着下，不用重来
- **后台继续**：切到别的应用仍会下载，通知栏显示进度
- **完成提醒**：系统下载器完成后会提示，下载过程中不叠加进度通知

### 4. 转换成什么

| 类型 | 目标格式 |
|---|---|
| **视频** | MP4 · MKV · MOV · WebM · TS · MTS · AVI · FLV · WMV · M4V · 3GP · MPG · VOB · OGV · F4V · ASF · GIF · 动态 WebP |
| **音频** | MP3 · M4A · AAC · FLAC · WAV · OGG · OPUS · AIFF · WMA · AMR · AC3 · MKA · AU · CAF · M4B · WavPack |
| **图片** | JPG · PNG · WebP · BMP · TIFF · HEIF · HEIC · AVIF · ICO · TGA · PPM · DDS · PDF |
| **文档** | PDF · TXT · Markdown · HTML · PNG · JPG · WebP · BMP（PDF 与文本类互转；Office 文档提取文字） |
| **数据** | JSON · JSON Lines · YAML · TOML · XML · CSV · TSV |
| **字幕** | SRT · WebVTT · ASS · LRC · 纯文字稿 |
| **压缩包** | ZIP · TAR · TAR.GZ |
| **字体** | TTF · OTF · WOFF |

> 格式能力会受设备影响：HEIF/HEIC 输出依赖系统 HEVC 编码器与 HEIF 封装器，AVIF/JXL 等依赖对应编码器；不可用时应用会给出明确提示，而不是产出坏文件。

### 5. 界面

- **HyperOS 风格**：基于 [Miuix](https://github.com/compose-miuix-ui/miuix) 构建
- **两种底栏**：Xiaomi HyperOS 风格（默认）/ iOS 液态玻璃风格
- **宽屏适配**：平板与横屏自动切换侧边导航栏
- **深浅色与纯黑**：跟随系统 / 浅色模式 / 深色模式，深色下可开纯黑背景
- **Monet 动态色彩**：可选，从壁纸取色（默认关闭）
- **界面缩放**：可调

---

## 快速开始

1. 在支持的平台里点「分享」→ 复制链接
2. 打开 Omni，粘贴到首页输入框
3. 等待解析，勾选想下载的内容
4. 点下载，任务会出现在「下载」页
5. 想换格式时，到「转换」页选文件与目标格式

文件默认保存到 `Omni/OmniDownload/`（转换结果在 `Omni/格式转换/`），可在设置中修改。

---

## 安装

从 [Releases](https://github.com/AshCrest704/Omni/releases) 下载 APK 安装。

- **Android 16（API 36）及以上**
- **仅支持 arm64-v8a**（绝大多数现代手机）
- 安装包约 19 MB（内含 FFmpeg）
- 不需要 Root

---

## 需要知道的事

### 下载

- **不进系统相册**：文件保存到下载目录，从文件管理器查看
- **抖音主页批量下载**：未实现；需要登录 Cookie，本项目不做登录
- **B 站 DASH 不自动合并**：视频轨与音频轨分别保存，可在本应用内或自行合并
- **部分内容需要登录**：匿名接口受限时会明确提示
- **平台接口可能失效**：使用非官方接口，平台改版后解析器可能需要更新

### 转换

- **视频编码**：不使用 GPL 的 `libx264/libx265`，H.264/H.265 走设备硬件编码器
- **HEIF / HEIC**：依赖设备支持，不支持时会明确报错
- **Office 文档**：只做文字提取，不还原排版、样式、图片
- **压缩包**：支持 ZIP/TAR/TGZ 打包与解包；7z/RAR 等需要额外库，暂不支持
- **JPEG XL**：当前 FFmpeg 发行版无对应编码器

### 隐私

Omni 在设备本地完成解析、下载与转换，不上传你的文件，也不存储平台账号凭据。

---

## 参与开发

Omni 是开源项目，欢迎通过 Issue 反馈问题、提出建议，也欢迎提交代码改进。

如果你打算提交 Pull Request：

- 先说明要解决的问题，避免大改动与已有工作重复
- 改动尽量集中，便于审查
- 涉及界面或转换能力时，请说明验证过的设备与场景
- 提交信息直接描述改动本身即可

---

## 开源许可

本项目以 [Apache License 2.0](LICENSE) 发布。第三方组件与参考项目的完整归属见 [NOTICE](NOTICE)。

主要依赖：[Miuix](https://github.com/compose-miuix-ui/miuix)（UI）、[FFmpegKit](https://github.com/ffmpegkit-maintained/ffmpeg-kit)（转码）、[AndroidX](https://developer.android.com/jetpack)、[Hilt](https://dagger.dev)、[OkHttp](https://square.github.io/okhttp)、[Coil](https://coil-kt.github.io/coil)、[Room](https://developer.android.com/jetpack/androidx/releases/room)、[HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass)。

### FFmpeg

使用 LGPL 变体，未启用 `--enable-gpl` / `--enable-nonfree`，不含 `libx264/libx265`。FFmpeg 以独立 `.so` 分发，满足 LGPL 可替换要求；各组件协议全文随 APK 分发。

### 致谢

界面与交互参考了以下项目（非运行时依赖）：

- [Miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）
- [Mishka](https://github.com/YuKongA/Mishka)（GPL-3.0）—— 仅借鉴交互与布局思路，未复制其 GPL 代码
- [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）—— iOS 液态玻璃效果
- [OmniDownloader](https://github.com/baishu136/OmniDownloader)（MIT）—— 抖音 WebView 捕获方案
- Eta / Melox（GPL-3.0）—— 页面骨架参考

---

## 免责声明

本应用仅提供技术工具，**不存储、不分发任何内容**。

请仅下载你拥有权利或已获授权的内容，并遵守各平台服务条款。因使用本应用产生的任何法律责任由使用者承担。

---

## 问题反馈

遇到 bug 或有功能建议，请到 [Issues](https://github.com/AshCrest704/Omni/issues) 反馈。
