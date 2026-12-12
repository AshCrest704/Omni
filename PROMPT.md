# Omni · 项目规格（PROMPT.md）

> 本项目唯一权威规格文件。任何与历史对话冲突之处，以本文件为准。

## 版本与变更记录

| 版本 | 日期 | 变更摘要 |
|---|---|---|
| v1.0 | 2026-12-12 | 项目建立：15 平台解析器、可续传下载引擎、三引擎转换器、Miuix Glass UI 全量落地。99 个单元测试全绿；release APK 1.77 MB |
| v1.1 | 2026-12-12 | 打包 FFmpeg（LGPL-3.0）；修复启动闪退（manifest 类名）；Kotlin 升至 2.5.0 并解决 Hilt 元数据冲突。release APK 19.07 MB |
| v2.0 | 2026-12-12 | 全面转向 Miuix Glass：所有顶栏改 `GlassTopAppBar`、功能按钮改 `GlassIconButton`、下载页改 `GlassSegmentedTabRow`、设置下拉改 `GlassDropdownPopup`；新增 iOS 液态玻璃底栏；主题默认关闭 Monet 并加配图选择；转换页按源类型过滤目标格式；抖音新增 WebView 注入兜底。148 个单元测试全绿 |

### 验收状态（实测，v2.0）

| 项 | 结果 |
|---|---|
| `:app:compileDebugKotlin` | 通过（Kotlin 2.5.0） |
| 单元测试 | **148 个全绿** |
| `:app:assembleRelease` | 通过（R8 + 资源压缩） |
| 签名校验 | `apksigner verify` 通过 |
| ABI | `native-code: 'arm64-v8a'` |
| `extractNativeLibs` | `true`（legacy packaging 生效） |
| FFmpeg 类保留 | R8 mapping 确认 `com.arthenica.ffmpegkit.**` 未混淆 |

### v2.0 关键变更

**UI 全面 Miuix 化**
- 删除全部自绘组件（`clickableNoRipple` / `nestedScrollTopBar` / `VariantRow` / `ContentToggle` / `MetaText` / `CapabilityLine` / `TopBarIconButton`）
- 顶栏统一 `GlassTopAppBar`，左右功能按钮统一 `GlassIconButton`（圆形玻璃、无文字）
- 设置页下拉统一 `GlassDropdownPopup`（`BoxScope` 组件，需锚点 + `show` 参数保持 composed）
- 下载页筛选统一 `GlassSegmentedTabRow`（注意参数是 `selectedIndex`/`onSelect`，且要求非空 `Backdrop`）
- 新增 iOS 液态玻璃底栏（移植 Mishka `IosLiquidGlassNavigationBar` + 6 个辅助文件）

**主题**
- Monet 取色**默认关闭**（`useMonet = false`）
- 深浅模式改为配图卡片选择，配图随 Monet 开关变化（未开启用蓝青渐变，开启后取 `ThemeController` 实际配色）
- 「界面」分类内联：模糊 / 界面缩放 / 悬浮底栏 / 预测性返回手势 / 横移返回手势

**转换**
- 输出路径改为 `/storage/emulated/0/Omni/格式转换`（`RELATIVE_PATH = "Omni/格式转换"`，带 ROM 兼容回退）
- 删除「保留源文件」开关，行为固化为永不删除源文件
- 按源文件类型过滤目标格式：mp4 只出视频+音频目标，jpg 只出图片目标，绝不出现 PDF

**抖音**
- 免签名 HTTP 通道已全部关闭（实测：amemv 返回空正文、iteminfo 返回空正文、web detail 403）
- 新增 WebView 注入兜底：契约在 `parser-douyin`，执行器在 `core/downloader/capture`，适配在 `app/di`
- 三层防御识别「验证码动画伪装成视频」

### v1.1 修复的两个真实缺陷

1. **启动闪退：manifest 类名解析错位**
   `android:name=".OmniApp"` 会按 **namespace**（`com.ashcrest.omni`）解析成
   `com.ashcrest.omni.OmniApp`，但类实际在 `com.ashcrest.omni.app` 包下，
   导致 `ClassNotFoundException`。改为 `.app.OmniApp` / `.app.MainActivity`。

2. **Kotlin 2.5.0 与 Hilt 的元数据冲突**
   `dagger-compiler:2.61` 传递的 `kotlin-metadata-jvm:2.3.21` 最高只认元数据 2.4.0。
   解决方式是显式提升该库到 2.5.0，**不是**升级 KSP（KSP 无 2.5.0 版本）。详见 §0.2。

---

## 0. 环境事实（已实测）

| 项 | 实测值 |
|---|---|
| OS | Windows 11 amd64 |
| JDK | `D:\Android\DevelopmentEnvironment\jdk\25`（OpenJDK 25.0.5.1 Microsoft） |
| Gradle | 9.9.3（`D:\Android\DevelopmentEnvironment\gradle\9.9.3`） |
| Gradle 用户目录 | `GRADLE_USER_HOME=D:\Android\DevelopmentEnvironment\gradle-home` |
| Android SDK | `D:\Android\DevelopmentEnvironment\sdk` |
| 已装平台 | `android-36`、`android-37.0`、`android-37.0-2`、`android-37.2` |
| Build-Tools | `36.0.0`、`37.0.0` |
| 签名 | `D:\Android\Key\AshCrest.jks`（alias `AshCrest`） |

| 工具链版本 | 值 |
|---|---|
| Gradle | 9.9.3 |
| AGP | 9.5.3（内置 Kotlin 编译，**不应用** `org.jetbrains.kotlin.android`） |
| Kotlin | 2.5.0 |
| KSP | 2.3.15（当前最新，无 2.5.0 对应版本） |
| Hilt | 2.61 |

### 0.1 四条必须知道的工具链约束

1. **AGP 9 内置 Kotlin 编译** → 不再应用 `org.jetbrains.kotlin.android`
   （AGP 9 会直接报错）。Compose 编译器仍用 `org.jetbrains.kotlin.plugin.compose`。
2. **compileSdk 必须 37.2**（而非 37.0）→ Miuix 的 AAR metadata 声明
   `minCompileSdk=37` + `minCompileMinorSdk=2`。
   写法：`compileSdk { version = release(37) { minorApiLevel = 2 } }`。
3. **JVM target 必须 21** → `miuix-nav` 的内联函数按 JVM 21 编译；
   若项目是 17，调用 `rememberNavBackStack` 会报
   `Cannot inline bytecode built with JVM target 21 into ... JVM target 17`。
4. **`kotlin-metadata-jvm` 必须显式提升到 2.5.0** → 见 §0.2。

### 0.2 Kotlin 2.5.0 与 Hilt 的元数据冲突（必读）

`dagger-compiler:2.61` 传递依赖 `org.jetbrains.kotlin:kotlin-metadata-jvm:2.3.21`，
其内置解析器**最高只认元数据版本 2.4.0**。Kotlin 2.5.0 编译出的 class
元数据是 2.5.0，Hilt 处理时会抛：

```
错误: [Hilt] Provided Metadata instance has version 2.5.0,
while maximum supported version is 2.4.0.
To support newer versions, update the kotlin-metadata-jvm library.
```

**这不是 KSP 的问题。** KSP 当前最新就是 2.3.15（基于 Kotlin 2.3.20），
Maven Central 上不存在 2.5.0 版本的 KSP —— 不需要（也无法）升级 KSP。

解决办法是显式把 `kotlin-metadata-jvm` 提升到与 Kotlin 同版本，
它会覆盖 dagger 传递进来的旧版本（该库向前兼容，2.5.0 能读 2.3.x/2.4.x/2.5.0）：

```kotlin
// 每个使用 Hilt 的模块都要加
ksp(libs.hilt.compiler)
ksp(libs.kotlin.metadata.jvm)   // 覆盖 2.3.21 -> 2.5.0
```

验证是否生效：

```powershell
.\gradlew.bat :app:dependencies --configuration kspDebugKotlinProcessorClasspath
# 应看到：org.jetbrains.kotlin:kotlin-metadata-jvm:2.3.21 -> 2.5.0
```

### 0.3 FFmpeg 打包约束

1. **必须 `jniLibs { useLegacyPackaging = true }`** → 否则 Android 15+
   的压缩打包会让 `dlopen` 失败（`libc++_shared.so` 的 ELF 段需页对齐）。
2. **R8 必须保留 `com.arthenica.ffmpegkit.**`** → 核心逻辑在 JNI 层，
   R8 不知道哪些方法会被 native 回调，混淆后 release 包会
   `UnsatisfiedLinkError` 或静默不回调。
3. **仅 arm64-v8a** → AAR 里同时含 `x86_64`（36 MB）与 `arm64-v8a`（30 MB），
   `abiFilters` 只保留后者。

---

## 1. 项目标识（硬性，不得擅改）

| 项 | 值 |
|---|---|
| 应用名 | Omni |
| 包名 / applicationId | `com.ashcrest.omni` |
| minSdk | 36 |
| targetSdk | 37 |
| compileSdk | 37.2 |
| ABI | 仅 `arm64-v8a` |
| 语言 | 仅中文 |
| 版本号 | `1.0.0`（versionName 固定），versionCode 每次构建 +1 |
| 产物命名 | `Omni-1.0.0(N).apk` |
| 产物位置 | `D:\Android\Apk\Release`（正式）/ `D:\Android\Apk\Debug`（调试） |
| 项目位置 | `D:\Android\Code\Omni` |

---

## 2. 技术栈

| 层 | 选型 | 版本 |
|---|---|---|
| 语言 | Kotlin | 2.4.21（AGP 9 内置） |
| UI | Jetpack Compose + **Miuix 0.9.5-rc05** | Compose BOM 2026.12.00 |
| 设计语言 | HyperOS / MIUIX OS4 **Glass UI** | — |
| DI | Hilt | 2.61 |
| 数据库 | Room（WAL） | 2.8.5 |
| 偏好 | DataStore Preferences | 1.3.0 |
| 网络 | OkHttp（手写封装，**不用 Retrofit**） | 5.5.1 |
| 序列化 | kotlinx.serialization | 1.13.0 |
| 图片 | Coil 3 | 3.7.0 |
| HTML | Jsoup | 1.24.1 |
| 日志 | Timber | 5.0.1 |

### 2.1 为什么不用 Retrofit

各平台端点返回结构极不稳定，需要大量容错与多路径回退。
直接用 `Response` + `JsonElement` 手动取路径更可控，也能省掉约 400 KB。

### 2.2 为什么不用 ffmpeg

体积（arm64 单 ABI 约 15 MB）+ 授权成本（软件 H.264 编码器需 GPL）。
转换能力因此有明确边界，见 §6。

---

## 3. 模块结构

```
Omni/
├── app/                       应用壳：MainActivity、NavDisplay 路由、DI 装配
├── build-logic/               约定插件（AGP 9 + Kotlin 内置）
├── core/
│   ├── common/                AppResult / AppError / Formats / MediaNames / Urls / Platform
│   ├── ui/                    Miuix 主题、Glass 骨架、通用组件
│   ├── network/               HttpClients 矩阵、HttpFetcher、CookieJar、平台请求头
│   ├── datastore/             OmniSettings + SettingsRepository（DataStore）
│   ├── database/              Room 实体、DAO、迁移
│   ├── downloader/            下载引擎：Range 策略、续传、MediaStore 落盘、调度、前台服务
│   ├── converter/             转换引擎：Muxer / MediaCodec / Image 三路径
│   └── system/                厂商识别、内存压力、后台保活引导、系统适配
├── parser/
│   ├── parser-core/           IParser 契约、MediaInfo、ParserRegistry、ParseSupport
│   ├── parser-douyin/         抖音（含图集 / 实况 / CDN 直链）
│   ├── parser-kuaishou/       快手（INIT_STATE + APOLLO_STATE 双路）
│   ├── parser-bilibili/       B 站（DASH + WBI + CDN 镜像改写）
│   ├── parser-xiaohongshu/    小红书（undefined 清洗 + 图片 URL 归一化）
│   ├── parser-weibo/          微博（code=100000 才是成功）
│   ├── parser-netease/        网易云（eapi AES 加密）
│   ├── parser-toutiao/        今日头条
│   ├── parser-pipixia/        皮皮虾
│   ├── parser-pipigaoxiao/    皮皮搞笑
│   ├── parser-zuiyou/         最右
│   ├── parser-doubao/         豆包
│   ├── parser-jimeng/         即梦 AI
│   ├── parser-youtube/        YouTube（InnerTube 多客户端探针）
│   ├── parser-x/              X / Twitter（syndication）
│   └── parser-instagram/      Instagram
└── feature/
    ├── feature-home/          首页：粘贴 → 解析 → 内联勾选 → 下载
    ├── feature-download/      下载任务中心
    ├── feature-convert/       转格式
    └── feature-settings/      设置（含 6 个二级页）
```

### 3.1 依赖方向（单向，不得反向）

```
app → feature:* → core:* / parser:*
parser:* → parser-core → core:common / core:network
core:downloader → core:common / core:network / core:database / core:datastore / parser-core
```

**平台模块只做三件事**：识别链接 → 发请求 → 返回 `MediaInfo`。
不做 IO 调度、不做下载、不缓存 —— 换平台时下载引擎完全不用改。

---

## 4. 下载引擎

### 4.1 Range 语义（`HttpRangePolicy`）

| 状态码 | 含义 | 处理 |
|---|---|---|
| 200 | 服务器**忽略** Range | `accepted=false`，从 0 重下 |
| 206 | 正常续传 | 校验起点 == 本地字节数 |
| 416 | 本地已下完 | `total == existing` 视为完成 |
| 其它 | 异常 | 抛错 |

**必须校验起点**：`start != existing` 时直接抛错重下。
否则拼出来的文件是错位的 —— 表现为「能下载、能保存、打不开」。

### 4.2 实体指纹

续传前用 `ETag`（强校验，非 `W/` 开头）或 `Last-Modified` 校验实体未变。
CDN 换了文件却沿用同一 URL 时，直接把新文件后半段拼到旧文件后面会产出**静默损坏**的文件。

### 4.3 媒体头校验（最重要的一道防线）

CDN 在签名过期或风控时**不返回错误码**，而是返回 200 + 一段 HTML（登录页/验证页）。
不拦住的话，这段 HTML 会被原样写进 `.mp4`，用户得到「能下载、能保存、打不开」的文件。

两层防护：
1. `Content-Type` 是 `text/html` / `application/json` / `text/xml` → 直接判失败
2. 落盘后读前 64 字节校验魔数（`ftyp` / EBML / `FLV` / JPEG / PNG / GIF / WebP / ID3 / ADTS）

### 4.4 落盘位置

**统一走 `MediaStore.Downloads`**，不用 Images/Video/Audio 集合。

原因是 Android 对 `RELATIVE_PATH` 有硬性白名单，运行时抛异常强制：

| 集合 | 允许的顶层目录 |
|---|---|
| `MediaStore.Images` | `DCIM/`、`Pictures/` |
| `MediaStore.Video` | `DCIM/`、`Movies/`、`Video/` |
| `MediaStore.Audio` | `Music/`、`Audio/`、`Podcasts/`、`Ringtones/` |
| `MediaStore.Downloads` | `Download/`（**接受任意 MIME**） |

往 Images 写 `RELATIVE_PATH = Download/xxx` 会崩：
`IllegalArgumentException: Primary directory Download not allowed`。

**已知代价**：落在 Downloads 的图片/视频**不会出现在系统相册**。
这是「全部放 Download」的必然结果，不是 bug。

### 4.5 实况内容产出三份

| 产物 | 文件名 | 用途 |
|---|---|---|
| 原图 | `{文案}-原图-1.jpg` | 静态封面 |
| 视频 | `{文案}-视频-1.mp4` | 直接播放 |
| 动图 | `{文案}-动图-1.jpg` | 兼容 iOS 实况 / Android Motion Photo |

三者文件名必须互不相同，否则互相覆盖。

### 4.6 下载顺序（硬性）

**图片 → 动图 → 视频 → 音频**。

分四个阶段而不是「逐张图把三份一起产出」：用户对顺序的感知来自**文件出现的时间**。
若一张图产出三份再处理下一张，用户会看到图片和动图交错出现。

### 4.7 常态化持久化（金标联盟适配的真正底座）

每 5 秒把进行中任务的进度写一次 Room。

金标联盟「公平运行内存」的适配核心**不在「收到广播再处理」**，
而在于让状态在任意时刻都是可持久化、可恢复的。
即使内存查杀广播一个都没收到，最多也只丢 5 秒进度。

恢复有两条路径：
1. `BootResumeReceiver`（开机 / 应用更新广播）
2. `OmniApp.onCreate`（用户手动打开应用）

后者总能兜住 —— 即使用户曾「强行停止」应用（此时静态广播被系统冻结）。

---

## 5. 平台解析要点

### 5.1 短链展开的致命陷阱

**终止域判定只能对「跳转落点」生效，绝不能对起点生效。**

抖音 App 分享按钮生成的全是 `v.douyin.com` 短链，而 `v.douyin.com` 是
`douyin.com` 的子域。若对起点判定终止，会一跳都不跟就返回短链，
导致提取不到作品 ID → 用户看到「无法从链接中提取作品 ID」。
讽刺的是用户用的正是官方分享链接。

正确顺序：先发请求 → 读到 `Location` → 判断落点 → 是终点就停。

### 5.2 抖音

- 策略链：**详情接口优先**（分享页 SSR 已失效，`_ROUTER_DATA` 只剩页面元信息）
  → slidesinfo → 分享页兜底
- 去水印：`/playwm/` → `/play/`；`aweme.snssdk.com` 改写 host + `ratio=1080p`
- 清晰度：按 `width*height` 降序、再按 `bitrate` 降序；
  **顶层 `video.width/height` 不可信**（描述上传源，不是实际码流）
- 图集作品的顶层 `video` 节点装的是**背景音乐**，不能当视频轨
- 实况判定：`clip_type ∈ {3,5}` 或 `live_photo_type == 1` 或 `image.video != null`
- **必须识别 CDN 直链**：用户从下载页复制的 `douyinvod.com` 地址粘回首页应能直接下载

### 5.3 快手

- `window.INIT_STATE` 优先（合法 JSON），`__APOLLO_STATE__` 兜底
- INIT_STATE 的 photo key 以 `tusjoh` 开头（`photo` 位移混淆的结果）
- **APOLLO_STATE 不是合法 JSON**：含函数体、`;(:());` 残渣、尾逗号，
  三步清洗缺一不可
- 图集 `ext_params.atlas.list` 是相对路径，需拼 CDN 前缀

### 5.4 B 站

- `x/web-interface/view` → 分 P 的 `cid`；`x/player/playurl?qn=127&fnval=4048&fourk=1` → DASH
- **直链必须改写主机**：`upos-*` 原始域名在 App 外请求会 403 或限速到几十 KB/s，
  改为 `upos-sz-mirrorhw.bilivideo.com`
- 只接受 `avc` / `hev` / `hvc` 编码（`av01` / `vp9` 多数设备无法硬解）
- DASH 音视频分离，本应用不做合并，提供两个独立下载项并标注

### 5.5 小红书

- `window.__INITIAL_STATE__` 含**裸 `undefined`**，必须先替换成 `null` 再 parse
- `xsec_token` 必须原样带上，缺了大概率返回登录墙
- 图片 URL 是 `{id}!` 形式的相对 token，必须按 6 条规则归一化到
  `sns-img-hw.xhscdn.com`

### 5.6 微博

- `POST /tv/api/component?page=...`，body 是 **form 字段 `data`**（不是 JSON 请求体）
- **成功码是 `code == 100000`，不是 0** —— 判 0 会把所有成功当失败
- `urls{}` 的值是协议相对 URL（`//f.video.weibocdn.com/...`），必须补 `https:`

### 5.7 网易云

- eapi 加密：`AES/ECB/PKCS5Padding`，key = `e82ckenh8dichen8` 的 UTF-8 原始 16 字节
- 明文 = `path + "-36cd479b6b5-" + payload + "-36cd479b6b5-" + md5(...)`
- 输出小写 hex 作为 form 的 `params`
- 未登录时 `lossless` 返回空 url，必须继续降级到 `exhigh` / `standard`

### 5.8 YouTube

- InnerTube `player` 端点，多客户端探针（`VISIONOS` → `IOS` → `WEB`）
- 需要 `signatureCipher` 的格式直接跳过并标注（无 Rhino 无法解 n-sig）
- **不引入 NewPipeExtractor**：会把 Rhino（约 1.2 MB）连带进来

---

## 6. 转换能力

转换由 **FFmpeg 8.1.9**（`dev.ffmpegkit-maintained:ffmpeg-kit-full`，**LGPL-3.0**）
驱动，分四条路径按代价从低到高选择：

| 引擎 | 能力 | 耗时 |
|---|---|---|
| `MUXER` | 容器重封装（不重编码） | 秒级，无损 |
| `IMAGE` | 图片格式转换（Android Bitmap） | 毫秒级 |
| `FFMPEG` | 全格式转码 | 与文件大小成正比 |
| `MEDIACODEC` | 平台硬件编解码（兜底） | 较快 |

### 支持的目标格式

| 大类 | 格式 |
|---|---|
| 视频 | MP4 · MKV · MOV · WebM · TS · **GIF** · **动态 WebP** |
| 音频 | MP3 · M4A · AAC · **FLAC** · WAV · OGG · OPUS |
| 图片 | JPG · PNG · WebP |

### 关键实现细节

**GIF 必须两步滤镜**：直接 `-c:v gif` 的默认调色板只有 216 色，色带明显。
正确做法是 `palettegen` 统计实际画面生成 256 色调色板，再 `paletteuse` 应用。

**MKV/TS 优先 remux**：源编码能装进目标容器时用 `-c copy`，
1 GB 视频 5 秒完成且画质零损失；只有装不下才重编码。

**SAF 直通不复制文件**：`FFmpegKitConfig.getSafParameterForRead` 返回
`saf:content://...`，FFmpegKit 内部转成 `/proc/self/fd/N`。
1 GB 视频秒开，不占额外磁盘。

**H.264/H.265 走 MediaCodec 硬件路径**：`h264_mediacodec` / `hevc_mediacodec`。
`libx264`/`libx265` 只在 `ffmpeg-kit-full-gpl` 里，会传染 GPL-3.0 到整个应用，
因此刻意不引入。硬件编码速度约为软件编码的 5~20 倍，代价是输出确定性略低
（不同 SoC 的码控实现不同）。

### 仍不支持

- **AV1 编码**：`libaom` 在包里，但编码极慢（1 分钟视频要几十分钟），实际不可用
- **极老设备的 H.265 编码**：少数 SoC 缺 `hevc_mediacodec`，会明确报错而非静默失败

遇到不支持时**明确告知用户**，不产出损坏文件。

---

## 7. UI 规范（Miuix Glass）

### 7.1 唯一主题调用点

**整个应用只能有一个 `MiuixTheme(...)` 调用点。**

曾在 `if (pureBlack) MiuixTheme(...) else MiuixTheme(...)` 两个分支各写一次，
Compose 把它们当成两个不同调用位置 —— 切换纯黑背景时整棵子树被销毁重建，
导航栈随之丢失，页面跳回首页。

### 7.2 背景采样链

1. `rememberLayerBackdrop()` 创建采样源
2. 内容层 `layerBackdrop(backdrop)` 记录，且**必须同时画背景色**
3. 玻璃组件在**外层**采样这份 backdrop

只记录透明层时，玻璃采样到「什么都没有」，模糊会变成黑色涂抹块。

### 7.3 顶栏玻璃按钮常驻

`isContentScrolled` 只驱动标题折叠与渐进模糊带强度，
**不用它门控 backdrop** —— 否则内容不足一屏时（`canScrollBackward` 恒 false）
顶栏按钮没有玻璃底，表现为「只有长列表才有玻璃」。

### 7.4 间距规范

- 卡片水平 `12.dp`、组间底部 `12.dp`，**只赋值一次**
- `SmallTitle` 在 `Card` 外部且紧邻其前，中间不加 `Spacer`
  （它自带 `PaddingValues(28.dp, 8.dp)`）
- 列表底栏留白用 `contentPadding.bottom`，**不用** modifier padding ——
  否则列表滚不到底栏下方，玻璃底栏没有内容可以透出来

### 7.5 导航结构

- `NavDisplay`（`miuix-nav`）负责二级页转场
- `HorizontalPager` 负责 4 个 Tab 切换
- **Tab 切换不压栈**，只有二级页压栈
- `swipeDismiss` 只在二级页启用（一级页横向手势属于 pager）
- 不拦截 `onBackPressed`，返回完全交给 `NavDisplay` + predictive back

### 7.6 Tab 与 Pager 的选中协调

直接传 `pagerState.currentPage` 给底栏会**抽动**：
弹簧动画中 `currentPage` 会在两页之间反复翻转，指示器跟着来回跑。

正确做法（`TabPagerState`）：
- 点击时**立即**置 `selectedPage` 为目标页
- 动画期间 `isNavigating = true`，不同步
- 动画结束后用实际页校正
- 新点击取消上一个 job，用 `navJob == myJob` 判断「我是不是最新的任务」

---

## 8. 金标联盟与厂商适配

### 8.1 已实现的项

| 能力 | 实现 |
|---|---|
| 深色模式声明 | Manifest `com.android.settings.support_dark_mode` |
| 字体缩放声明 | Manifest `android.settings.support_font_scale` |
| OriginOS 强制反色 | Manifest `android.vivo_nightmode_support = false` |
| 导航条适配 | `enableEdgeToEdge` + `enforceNavigationBarContrast = false` |
| 公平运行内存 | 候选广播监听 + **常态化持久化**（每 5 秒写库） |
| 安全访问控件 | 剪贴板仅用户主动触发；权限面最小化 |

### 8.2 关于内存广播的诚实说明

金标联盟的「公平运行内存机制」**没有公开一个四家厂商通用的稳定 Action 常量**。
各厂商文档里的名称不一致，部分仅在白名单应用间派发。

因此策略是：
1. 监听一组**候选** action，收到就处理，收不到不影响功能
2. 注册用 `RECEIVER_NOT_EXPORTED`，避免任意应用伪造压力信号打断下载
3. **真正的可靠底座是常态化持久化** —— 让状态随时可恢复

### 8.3 明确不申请的权限

- `QUERY_ALL_PACKAGES`（不需要枚举已安装应用）
- 无障碍服务（没有自动化需求）
- `READ_SMS` / `READ_CONTACTS` 等与功能无关的权限

权限面越小，审核与用户信任成本越低。

---

## 9. 硬性禁止事项

1. 不得修改 §1 的 minSdk / targetSdk / 包名 / ABI / 语言 / 路径，除非用户明确同意。
2. 不得删除 `D:\Android\Key` 下任何文件。
3. 不得引入会显著增大 APK 的重型依赖（ffmpeg、yt-dlp 二进制、完整 ExoPlayer）。
4. 不得在代码中硬编码签名口令、Cookie、密钥。
5. 不得跳过完整性校验直接声称「已实现工业级」。
6. 不得在未告知的情况下更改产物落盘路径或命名规则。

---

## 10. 已知限制（诚实清单）

| 限制 | 原因 | 影响 |
|---|---|---|
| 产物不进系统相册 | 全部走 `MediaStore.Downloads` | 需从文件管理器查看 |
| 抖音主页批量未实现 | 需要登录 Cookie，本项目不做登录 | 只能逐个作品解析 |
| B 站 DASH 不合并 | 需要额外选择，避免默认行为过重 | 需分别保存视频轨与音频轨 |
| AV1 编码不可用 | `libaom` 编码极慢（1 分钟视频数十分钟） | 明确告知用户 |
| 部分平台需登录 | 匿名接口受限 | 报「需要登录」而非「解析失败」 |
| 平台接口随时可能改版 | 非官方接口 | 解析器按模块隔离，改版只改一个模块 |
| 自动读剪贴板默认关闭 | 合规（安全访问控件） | 需用户在设置里显式开启 |
| 安装包 19 MB | 含 FFmpeg（arm64 约 30 MB 未压缩） | 可接受；若要减半可换 `ffmpeg-kit-audio` |

---

## 11. 测试覆盖（99 个用例）

| 模块 | 用例数 | 守护的关键行为 |
|---|---|---|
| `core:common` | 51 | 域名标签比较（防 `evil-douyin.com` 冒充）、文件名 UTF-8 截断不劈开代理对、画质按短边判定、错误消息必为中文 |
| `core:downloader` | 30 | 短链终止域只在落点判定、媒体头校验拦住 HTML 登录页、Range 分片计划无缝覆盖、强 ETag 校验 |
| `parser:parser-core` | 18 | JSON 括号配对跳过字符串字面量、裸 `undefined` 清洗、`JsonNull` 不当成字符串 `"null"`、深度搜索有 guard |

### 测试发现的两个真实缺陷（已修复）

1. **`JsonNull` 被当成字符串 `"null"`**
   `JsonNull` 是 `JsonPrimitive` 的子类，`content` 是字面量 `"null"`。
   只判 `is JsonPrimitive` 会让 `["a", null, "b"]` 被读成 `["a", "null", "b"]`，
   下游把它当真实 URL 去请求，得到 404。

2. **`versionCode = 0` 被 aapt 丢弃**
   初版让 debug 不占号段，结果 `versionCode` 从清单里消失
   （表现为 `versionCode=''`），安装时直接失败。
   现在 debug 与 release 共用号段、同步自增。
