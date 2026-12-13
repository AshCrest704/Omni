# Omni

**全能媒体下载与文件转换** —— 一个基于 Miuix（HyperOS 设计语言）的 Android 工具应用。

[![Android CI](https://github.com/AshCrest704/Omni/actions/workflows/ci.yml/badge.svg)](https://github.com/AshCrest704/Omni/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-36%2B-brightgreen.svg)](https://www.android.com)

---

## 这是什么

把网页上的视频、音频、图片保存到本地，再把它们转成你需要的格式。

粘贴一条分享链接，Omni 会解析出这个作品里所有可下载的内容——视频、封面、音轨、实况动图——让你挑要哪些，然后下载到手机里。下载完的文件如果格式不合适，可以直接转成别的格式。

不需要登录任何平台账号，也不需要 Root。

---

## 能下载什么

支持 **15 个平台**：

| 平台 | 说明 |
|---|---|
| 抖音 | 视频、图集、实况动图；官方分享短链直接可用 |
| 快手 | 视频、图集 |
| B 站 | 视频轨与音频轨（DASH 分离轨分别保存） |
| 小红书 | 笔记视频与图片 |
| 微博 | 视频 |
| 网易云音乐 | 歌曲音频 |
| 今日头条 | 视频 |
| 皮皮虾 / 皮皮搞笑 / 最右 | 视频 |
| 豆包 / 即梦 | AI 生成内容 |
| YouTube | 视频与音频 |
| X（Twitter） | 视频 |
| Instagram | 视频与图片 |

**一个链接可能产出多份文件**：比如抖音作品既有视频又有封面，你可以只勾选想要的；B 站的视频和音频是分开的两条轨，会分别保存。

---

## 能转换什么

| 类型 | 支持的目标格式 |
|---|---|
| **视频** | MP4 · MKV · WebM · MOV · GIF |
| **音频** | MP3 · M4A · AAC · FLAC · WAV · OGG · OPUS |
| **图片** | WebP · JPG · PNG |

可选格式会**按源文件类型自动过滤**——比如 MP4 不会给你「转成 PDF」这种无意义的选项。

视频转码优先走手机的**硬件编码器**，速度快、发热低。

---

## 下载功能

- **多任务并行**：同时下载多个文件，并发数可手动指定，也可以交给智能调度
- **智能调度**：根据当前网络（Wi-Fi / 移动数据）和文件大小自动决定并发数与分片数，避免一开下载就把流量吃光
- **分片加速**：单个大文件拆成多段并行下载，最大 16 段
- **断点续传**：中断后可以接着下，不用从头开始
- **后台下载**：切到别的应用也会继续，有通知栏进度
- **可选择下载器**：用 Omni 自建引擎（支持分片与续传），或交给系统下载器

---

## 界面

- **HyperOS 风格**：基于 [Miuix](https://github.com/compose-miuix-ui/miuix) 构建，玻璃材质、渐进式模糊、悬浮控件
- **两种底栏**：Xiaomi HyperOS 风格（默认）/ iOS 液态玻璃风格，可在设置里切换
- **宽屏适配**：平板和横屏手机自动切换成侧边导航栏
- **深浅色与纯黑**：跟随系统 / 强制浅色 / 强制深色，深色下可开纯黑背景
- **Monet 动态色彩**：可选，从壁纸取色（默认关闭）
- **界面缩放**：可调

---

## 使用

1. 在任意支持的平台里点「分享」→ 复制链接
2. 打开 Omni，粘贴到输入框
3. 等待解析，勾选想要的内容
4. 点下载

文件默认保存到 `Omni/OmniDownload/`（转换结果在 `Omni/格式转换/`），可以在设置里改成自定义目录。

---

## 安装

从 [Releases](https://github.com/AshCrest704/Omni/releases) 下载 APK 安装。

- 需要 **Android 16（API 36）及以上**
- 仅支持 **arm64-v8a**（绝大多数现代手机）
- 安装包约 19 MB（内含 FFmpeg，用于格式转换）

---

## 已知限制

| 限制 | 说明 |
|---|---|
| 文件不进系统相册 | 全部保存到「下载」目录，需从文件管理器查看 |
| 抖音主页批量下载 | 未实现，需要登录 Cookie，本项目不做登录 |
| B 站 DASH 不自动合并 | 视频轨与音频轨分别保存，需自行合并 |
| AV1 编码不可用 | 编码速度极慢（1 分钟视频要数十分钟），明确不支持 |
| 部分内容需要登录 | 匿名接口受限，会提示「需要登录」而不是笼统报错 |
| 平台接口可能失效 | 用的是非官方接口，平台改版后解析器需要更新 |

---

## 开源许可

本项目以 [Apache License 2.0](LICENSE) 发布。第三方组件与参考项目的完整归属说明见 [NOTICE](NOTICE)。

### 使用的开源项目

主要依赖：[Miuix](https://github.com/compose-miuix-ui/miuix)（UI）、[FFmpegKit](https://github.com/ffmpegkit-maintained/ffmpeg-kit)（转码）、[AndroidX](https://developer.android.com/jetpack)、[Hilt](https://dagger.dev)、[OkHttp](https://square.github.io/okhttp)、[Coil](https://coil-kt.github.io/coil)、[Room](https://developer.android.com/jetpack/androidx/releases/room)、[HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) 等。

### 关于 FFmpeg

本项目使用 **LGPL 变体**的 FFmpegKit：

- 未启用 `--enable-gpl` / `--enable-nonfree`
- **不含 `libx264` / `libx265`**（GPL 传染组件）
- 因此不提供软件 H.264/H.265 编码，视频编码走平台 `MediaCodec` 硬件路径
- FFmpeg 以独立 `.so` 分发，满足 LGPL 的可替换要求
- 各组件协议全文随 APK 分发（`res/raw/license_*.txt`）

### 致谢

界面与交互参考了以下项目（**非运行时依赖**）：

- [Miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）—— 组件用法、页面结构、OS3 背景效果
- [Mishka](https://github.com/YuKongA/Mishka)（GPL-3.0）—— 设计参考；仅借鉴交互与布局思路，未复制其 GPL 代码
- [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）—— iOS 液态玻璃底栏
- [OmniDownloader](https://github.com/baishu136/OmniDownloader)（MIT）—— 抖音 WebView 捕获方案
- Eta / Melox（GPL-3.0）—— 页面骨架参考

---

## 免责声明

本应用仅提供技术工具，**不存储、不分发任何内容**。

请仅下载你拥有权利或已获授权的内容，并遵守各平台的服务条款。因使用本应用产生的任何法律责任由使用者自行承担。

---

## 问题反馈

遇到 bug 或有功能建议，请到 [Issues](https://github.com/AshCrest704/Omni/issues) 反馈。

> **关于本 README 的更新**：它面向使用者介绍**功能**，因此只在新增功能时才更新
> （例如新增一个下载平台、新增一种转换格式、新增一个功能模块）。
> 修 bug、调界面、升级依赖、重构代码都不需要改它。
