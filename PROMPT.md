# Omni · 项目规格（PROMPT.md）

> 本项目唯一权威规格文件。任何与历史对话冲突之处，以本文件为准。

## 版本与变更记录

| 版本 | 日期 | 变更摘要 |
|---|---|---|
| v1.0 | 2026-12-12 | 项目建立：15 平台解析器、可续传下载引擎、三引擎转换器、Miuix Glass UI 全量落地。99 个单元测试全绿；release APK 1.77 MB |
| v1.1 | 2026-12-12 | 打包 FFmpeg（LGPL-3.0）；修复启动闪退（manifest 类名）；Kotlin 升至 2.5.0 并解决 Hilt 元数据冲突。release APK 19.07 MB |
| v2.0 | 2026-12-12 | 全面转向 Miuix Glass：所有顶栏改 `GlassTopAppBar`、功能按钮改 `GlassIconButton`、下载页改 `GlassSegmentedTabRow`、设置下拉改 `GlassDropdownPopup`；新增 iOS 液态玻璃底栏；主题默认关闭 Monet 并加配图选择；转换页按源类型过滤目标格式；抖音新增 WebView 注入兜底。148 个单元测试全绿 |
| v2.1 | 2026-12-13 | Miuix 升级 rc06；顶栏开启渐进模糊；悬浮玻璃按钮常驻；底栏图标加大加粗；主题页拆分「界面/导航」、跟随系统也有配图选中框、加纯黑背景、Monet 扩展项带动画；下载页切换加过渡动画；清晰度改下拉；下拉补触感；并发加「无限制」、分片加 16，智能模式改为按网络与文件大小动态决策；下载与转换统一落到 `Omni/` 下 |
| v2.2 | 2026-12-13 | 修复 Monet 配色未下发给 Glass（双层 MiuixTheme）；修复预测性返回开关（HiddenApiBypass + manifest 去静态声明）；新增 TopLayer 解决浮层被底栏遮挡；宽屏适配 GlassNavigationRail；小窗渐进模糊裁切规避；悬浮按钮改回「滚动才浮起」；路径展示去掉前导 `/` |
| v2.3 | 2026-12-13 | 横屏 `displayCutout` inset；悬浮控件粘滞触发（修复 `overscrollOffset` 恒为 0 的真根因）；小窗渐进模糊恢复（上轮为误判）；关于页重构为 OS3 Foreground Blur 并合并开源许可；设备型号与代号识别；下载页 Tab 改弹簧切页；下载路径改 `Omni/OmniDownload`。220 个单测全绿 |
| v2.4 | 2026-12-13 | 修复 `.bin` 扩展名（`extensionFor` 兜底语义重写 + Content-Type 落盘前校正）；实现系统下载器；关于页 logo 随滚动上移 + 真 App 图标；通知权限首次启动申请与开关联动；底栏改名「媒体」+ 换图标（wght=330）；悬浮控件下滑回落；下载页 Tab 与底栏共用 `TabPagerState`。234 个单测全绿 |
| v2.5 | 2026-12-13 | 优化 APK 体积 19.59 → 19.04 MB（移除未使用的 jsoup / WorkManager 依赖、清理失效 proguard 规则、收窄 parser-core 过度保留）。dex 4.93 → 4.38 MB |
| v2.6 | 2026-12-13 | 宽屏 Rail 改为悬浮覆盖（修复内容被裁切）；关于页精简为只保留开源许可 + 项目链接；**29 → 5 个 Gradle 模块**重构（零功能损失）；Apache-2.0 开源（LICENSE + NOTICE + 公开 CI + README）。234 个单测全绿 |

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
| Gradle | 9.9.4（工程 Wrapper；本机仍用 `D:\Android\DevelopmentEnvironment\gradle\9.9.3` 构建） |
| Gradle 用户目录 | `GRADLE_USER_HOME=D:\Android\DevelopmentEnvironment\gradle-home` |
| Android SDK | `D:\Android\DevelopmentEnvironment\sdk` |
| 已装平台 | `android-36`、`android-37.0`、`android-37.0-2`、`android-37.2` |
| Build-Tools | `36.0.0`、`37.0.0` |
| 签名 | `D:\Android\Key\AshCrest.jks`（alias `AshCrest`） |

| 工具链版本 | 值 |
|---|---|
| Gradle | 9.9.4 |
| AGP | 9.5.3（内置 Kotlin 编译，**不应用** `org.jetbrains.kotlin.android`） |
| Kotlin | 2.5.0 |
| KSP | 2.3.16（当前最新；无 2.5.0 对应版本） |
| Hilt | 2.61 |
| Miuix | 0.9.5-rc06 |

### 0.0 Miuix rc05 → rc06 升级要点

已升级到 `0.9.5-rc06`（commit `5c732e1181e5d7d1d19b36fcd1c93fdc6cc5014e`）。
本项目受影响的只有两处，均已确认无碍：

1. **`rememberLayerBackdrop` 移除 `onDraw` 参数** —— 本项目从未使用该参数，
   全部走 `backgroundColor = MiuixTheme.colorScheme.surface`，无需改动。
2. **`NavigationBarDefaults.ItemHeight` 64.dp → 56.dp** —— 本项目未硬编码该项高度，
   底栏高度由组件自身决定，自动跟随。

另有一项**收益**：rc06 的 `LayerBackdrop` 新增了祖先捕获检测与自采样保护
（`BackdropCaptureObserver` + `activeBackdropRecordings`），
会自动跳过自身采样并打印一次性诊断警告 —— 正好治「玻璃层采样到自己」的常见错误。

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

**这不是 KSP 的问题。** KSP 当前最新是 2.3.16（基于 Kotlin 2.3.20），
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

**5 个 Gradle 模块**（v2.6 起；此前是 29 个，过度拆分已合并）。
**包名与合并前完全一致** —— 只合并 Gradle 模块，源码分包不动。

```
Omni/
├── app/                       应用壳：MainActivity、NavDisplay 路由、DI 装配
├── build-logic/               约定插件（AGP 9 + Kotlin 内置）
├── core/                      数据层与基础设施（原 core:* 8 个模块）
│   ├── common/                AppResult / AppError / Formats / MediaNames / Urls / Platform
│   ├── ui/                    Miuix 主题、Glass 骨架、通用组件、effect（OS3 背景）
│   ├── network/               HttpClients 矩阵、HttpFetcher、CookieJar、平台请求头
│   ├── datastore/             OmniSettings + SettingsRepository（DataStore）
│   ├── database/              Room 实体、DAO、迁移
│   ├── downloader/            下载引擎：Range 策略、续传、MediaStore 落盘、调度、前台服务
│   ├── converter/             转换引擎：Muxer / MediaCodec / Image 三路径
│   ├── system/                设备识别、通知权限、后台保活引导
│   └── parser/core/           ⚠️ IParser 契约、MediaInfo、TrackVariant、ParseResult
├── parser/                    15 个平台解析器（原 parser:* 16 个模块）
│   ├── douyin/                抖音（含图集 / 实况 / CDN 直链）
│   ├── kuaishou/              快手（INIT_STATE + APOLLO_STATE 双路）
│   ├── bilibili/              B 站（DASH + WBI + CDN 镜像改写）
│   ├── xiaohongshu/           小红书（undefined 清洗 + 图片 URL 归一化）
│   ├── weibo/                 微博（code=100000 才是成功）
│   ├── netease/               网易云（eapi AES 加密）
│   ├── toutiao/ pipixia/ pipigaoxiao/ zuiyou/ doubao/ jimeng/
│   └── youtube/ x/ instagram/
└── feature/                   4 个一级页面（原 feature:* 4 个模块）
    ├── home/                  媒体页：粘贴 → 解析 → 内联勾选 → 下载
    ├── download/              下载任务中心
    ├── convert/               转格式
    └── settings/              设置（含 6 个二级页）
```

### 3.1 依赖方向（单向，不得反向）

```
:app → :feature → :parser → :core
:app → :parser / :core
```

**⚠️ 为什么 `parser.core` 包物理位于 `:core` 模块**：
`core:downloader` 的 `DownloadPlanner` / `MediaJob` 以 `MediaInfo` / `TrackVariant`
作为**输入形态**，而 parser-core 又反向依赖 `core:common` / `core:network`。
合成两个大模块后这会变成 `:core ⇄ :parser` 循环依赖。
解法是把 `com.ashcrest.omni.parser.core` 这个**纯数据契约包**下沉到 `:core`
（它本来就只依赖 core:common / core:network，是层级最低的一层），
包名与源文件内容一行未改，只是换了 Gradle 模块归属。

**平台模块只做三件事**：识别链接 → 发请求 → 返回 `MediaInfo`。
不做 IO 调度、不做下载、不缓存 —— 换平台时下载引擎完全不用改。

### 3.2 合并时踩过的两个「静默失效」坑

1. **manifest 相对类名**：`core:downloader` 的 manifest 原本写
   `.service.DownloadForegroundService`，解析为 `...core.downloader.service.X`。
   合并后 namespace 变 `com.ashcrest.omni.core`，相对写法会错解析成
   `...core.service.X` —— 前台下载服务与开机恢复广播会**静默失效且编译不报错**。
   已全部改全限定名。
2. **Compose BOM 必须 `api(platform(...))`**：`:core` 用 `api` 把 Compose/Miuix
   传给下游，而 `libs.androidx.compose.*` 坐标不带版本号。BOM 若留在
   `implementation` 里，下游会报 `Could not find androidx.compose.material3:material3:`（空版本）。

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
| `MediaStore.Downloads` | 任意非受保护目录（**接受任意 MIME**） |

往 Images 写 `RELATIVE_PATH = Download/xxx` 会崩：
`IllegalArgumentException: Primary directory Download not allowed`。

#### 路径约定（`OmniPaths`）

| 产物 | `RELATIVE_PATH` | 实际落点 | UI 展示 |
|---|---|---|---|
| 下载 | `Omni/OmniDownload` | `/storage/emulated/0/Omni/OmniDownload/` | `Omni/OmniDownload` |
| 转换 | `Omni/格式转换` | `/storage/emulated/0/Omni/格式转换/` | `Omni/格式转换` |

关键点：`RELATIVE_PATH` 相对**存储卷根**，不是相对集合默认目录。
所以写 `Omni/OmniDownload` 就落到 `/storage/emulated/0/Omni/OmniDownload/`，
**不需要**加 `Download/` 前缀（加了会变成 `Download/Omni/OmniDownload`）。

展示时统一用 `OmniPaths.displayPath()` 折叠掉 `/storage/emulated/0/` 前缀 ——
这个前缀恒长 19 字符，对用户没有信息量。

自定义目录走 SAF，`treeUriToDisplayPath()` 把
`primary:Omni/OmniDownload` 解析成 `Omni/OmniDownload`（展示时去掉前导 `/`）。

两条路都保留 ROM 兼容回退：主路径 insert 被 MediaProvider 拒绝时
自动降级到 `Download/Omni/...`，保证不因一次 insert 失败丢掉产物。
降级只影响落盘位置，UI 文案恒按主路径展示。

**已知代价**：落在 Downloads 的图片/视频**不会出现在系统相册**。
这是「全部放 Omni 目录」的必然结果，不是 bug。

### 4.4.1 智能调度（并发与分片）

`0`（智能）不再是写死的常数，而是按三个维度动态决策（`SmartScheduling`）：

**并发数** = 网络特征基线 ± 文件大小修正，再受任务数上限约束

| 网络 | 基线 | 说明 |
|---|---|---|
| 高速网络（以太网/Wi-Fi 6+） | 4 | 带宽充裕 |
| Wi-Fi | 3 | |
| 5G | 2 | 运营商 QoS 对多连接更严 |
| 4G 及以下 | 1 | 并发收益低，易触发限速 |
| 按流量计费 | 1 | |
| 未知 | 2 | 保守取值 |

修正项：
- 平均文件 < 4 MiB → +2（等待时间可重叠，并发更划算）
- 平均文件 > 512 MiB → −1（受单流带宽限制，提高并发反而每个流都变慢）
- 待下载 ≤ 2 个任务 → 上限 2（开满没意义）

**分片数** = min(网络建议上限, 文件大小档位)，且 `supportsRange=false` 或计量网络时固定 1

| 文件大小 | 分片因子 |
|---|---|
| < 8 MiB | 1（分片得不偿失） |
| 8–64 MiB | 2 |
| 64–512 MiB | 4 |
| ≥ 512 MiB | 8 |

分片收益随数量**递减**：4 片约拿到 80% 理论收益，8 片约 90%，
16 片之后基本被建连与乱序重传吃掉。

**每次调度都重新探测网络**：用户可能中途从 Wi-Fi 切到移动网络，
若沿用启动时的并发数会瞬间吃掉几百 MB 流量。

### 4.4.2 扩展名推导（`.bin` 问题的正确解法）

**症状**：下载下来的文件是 `.bin`，自建引擎和系统下载器**都会**中招。

**根因**：`MediaNames.extensionFor(mime)` 在 mime 为 null / 匹配不上时**写死返回 `"bin"`**。
抖音/快手 CDN 直链是无扩展名哈希
（`https://v26-luna.douyinvod.com/xxx/video/tos/cn/xxx/?a=6383`）→
`extensionFromUrl` 返回 null → 落到 `extensionFor(null)` → `"bin"`。

**为什么必须在推导层修，不能靠引擎补**：系统下载器的文件名在 `enqueue` 那刻就进了系统库，
之后无法回写。所以兜底语义错了，两个引擎都会错。

**修法**：

1. `extensionFor(mime, fallback: String)` —— **fallback 必填**，
   编译器强制每个调用方想清楚「这类媒体没有 MIME 时该是什么格式」
2. `DownloadPlanner.resolveExtension(url, mime, fallback)` 按媒体类型给兜底：
   视频主链 `mp4` / 图片 `jpg` / 实况视频 `mp4` / 独立音轨 `m4a` / 配乐 `mp3`
3. `GENERIC_MIME_TYPES`（`application/octet-stream`、`binary/octet-stream`、
   `application/force-download`、`application/unknown` 等）一律视为**未知**，走媒体类型兜底
4. **非产物扩展名**：`.m3u8` / `.m4s` / `.ts` 不能当成品后缀
   （B站音频轨 URL 就是 `xxx.m4s`，旧代码会直接存成 `.m4s`）

**Content-Type 落盘前校正**（双保险）：
`ResumableTransfer.Result.Success` 带 `contentType`，`DownloadManager` 在
`MediaStoreWriter.publish` **之前**用 `MediaNames.correctedFileName(...)` 校正 DISPLAY_NAME，
并回写 DB（DAO 无改名列，用 `upsert`）。

**关键收敛条件**：只有 `!hasConcreteExtension(url)`（URL 本来没扩展名）才允许改写；
URL 自带扩展名时绝不覆盖 —— 避免把 `.jpeg` 改成 `.jpg`。

### 4.4.3 系统下载器

`OmniSettings.preferSystemDownloader` 此前只在设置页被读写，**从未实际调用** —— v2.4 才实现。

**落盘路径的真实限制**（AOSP 源码查证，非猜测）：

- `setDestinationInExternalPublicDir(dirType, subPath)` 的 **subPath 可以带子目录**
  （`setDestinationFromBase` 用 `Uri.withAppendedPath`，不转义 `/`；
  DownloadProvider 的 `generateSaveFile` 用 `new File(hint).getParentFile()` 建目录）
- **但不能落 `Omni/OmniDownload`**：targetSdk ≥ Q 时
  `Helpers.checkDestinationFileRestrictions` 只允许应用私有外部目录或
  `Environment.STANDARD_DIRECTORIES`（含 `Download`）。
  `/storage/emulated/0/Omni/...` 会抛 `SecurityException`
- 所以系统下载器统一落 **`Download/Omni/OmniDownload/`**
  （正好等于 `OmniPaths.DOWNLOAD_FALLBACK_RELATIVE_DIR`）

**这个分支是有损的**，不要假装能跟踪：不写 Room、不能暂停/续传/看进度。
Toast 明确告知「已交给系统下载器，可在通知栏查看进度」；
通知权限未授予时文案改为「通知权限未开启，进度不可见」。

`enqueue()` **实时读 settings**（不再用 `start()` 时的快照），用户中途切换下载器立即生效。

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

**整个应用只有一个主题根**，但内部允许**双层嵌套**：

```kotlin
MiuixTheme(controller = controller) {           // 外层：建立完整主题上下文
    MiuixTheme(colors = effectiveColors, content = content)  // 内层：局部覆盖（pureBlack）
}
```

### 为什么必须双层（这是 Monet 失效的根因）

Miuix 的两个 `MiuixTheme` 重载提供的 CompositionLocal 不同：

| 重载 | `LocalColors` | `LocalColorSchemeMode` |
|---|---|---|
| `MiuixTheme(controller=...)` | 提供 | **提供** |
| `MiuixTheme(colors=...)` | 提供 | **不提供** |

`LocalColorSchemeMode` 默认 `null`，公开 API `MiuixTheme.isDynamicColor` 读的就是它。

只调 `colors` 重载时 `isDynamicColor` **恒为 false**，于是 14 处 Glass 组件
（`GlassCardDefaults.color()`、`dynamicGlassMaterial()`、`GlassNavigationBar` 选中色、
`GlassTabRow` indicator、`GlassBottomSheetDefaults`、`GlassDialogButtonDefaults` 等）
全部走**静态材质分支**，表现为「开了 Monet 跟没开一样」。

注意：颜色 token 本身一直是对的（`LocalColors` 有下发），坏的是**分流开关**。

### 内层不能 remember Colors

Miuix 外层实现是 `remember { rawColors.copy() }.apply { updateColorsFrom(rawColors) }` ——
`updateColorsFrom` **原地改写同一个实例**（每个字段是 `mutableStateOf`）。
所以 `remember(colors)` 按实例身份做 key 会拿到过期副本。内层每次组合重新 copy。

### 仍然成立的约束

「只有一个主题根」是为了防止 `if/else` 两个分支导致子树重建丢导航栈。
双层是**固定结构**，不是条件分支，两者不冲突。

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

### 7.7 浮层必须走 TopLayer（否则被底栏遮挡）

**症状**：设置页点下拉，菜单下半部分被悬浮底栏盖住。

**根因**：`Scaffold` 用 `SubcomposeLayout`，**bottomBar 在 content 之后绘制**。
页面的 `GlassDropdownPopup` 画在 content 里，天然在底栏之下。

**解法**：`core/ui/.../component/TopLayer.kt` 提供应用级 overlay host。

```
MainShell
└─ TopLayerHostScope(forceOwnHost = true)
   ├─ MainShellContent（Scaffold + 底栏 + Rail）
   └─ TopLayerHost          ← 在底栏之后绘制，浮层天然在最上层
```

页面通过 `TopLayer { GlassDropdownPopup(...) }` 提交浮层。

**必须知道的两个坑**：

1. **二级页拿不到一级页的 CompositionLocal**。`ThemeSettingsScreen` 是
   `NavDisplay` 压栈的二级页，是 `MainShell` 的**兄弟节点**而非子节点。
   所以 `SettingsPage` 也要包一层 `TopLayerHostScope()`（默认参数：
   有父宿主就复用，没有就自建）。

2. **`TopLayerHost` 必须是裸 `fillMaxSize()` Box**，不画背景、不 clip ——
   这是 `anchorBounds`（`boundsInWindow()`）能正确对位的前提。

保持 `show` 参数驱动，**不要** `if (show)` 包裹，否则丢失离场动画。

### 7.8 渐进式模糊在小窗下的裁切（已规避）

**症状**：分屏/小窗时顶栏的 progressive band 把下方内容生硬截断。

**根因**（`GlassTopAppBar.kt` 代码层面确认）：`coveredHeight` 用
`maxOf(height, topInsets.getTop() + CollapsedHeight + bottomContentHeight)` ——
高度上限来自 **systemBars + 常量**，不是窗口实际高度；band 再
`Constraints.fixed(width, bandHeight)` 贴在 (0,0)，而 Compose 默认不裁剪越界子节点。
窗口变矮时 band 的裁剪轮廓与顶栏可见范围脱钩。

**规避**（`ProgressiveBlurPolicy.kt`）：`rememberAllowProgressiveBlur()`，两道判定任一命中即关闭：
- `Activity.isInMultiWindowMode == true`
- `LocalConfiguration.screenHeightDp in 1..339`（阈值刻意压低，不误伤横屏手机 360~480dp）

**只降级 `progressiveBlur`**，`backdrop` 照传，玻璃按钮材质不变。

### 7.9 悬浮玻璃按钮：滚动才浮起

`GlassTopAppBar` 的 `isContentScrolled` 不是 backdrop 采样门控，而是
`GlassHeaderContext.floating` + `materialProgress` 的驱动：
为 false 时 `keepMaterial = false`，按钮降级为实色填充。

**这里踩过一个真坑**：Miuix 的 `TopAppBarState.overscrollOffset` 只是普通字段，
**不会自动写** —— `overScrollVertical()` 的 `onOffsetChanged` 默认是 `null`。
所以只写 `.overScrollVertical()` 时 `overscrollOffset` **恒为 0f**，
任何基于它的判定都失效（这解释了「长列表能触发、短页面不能」的现象：
只有 `contentOffset` 路径在起作用）。

正确做法：`core/ui/.../TopBarFloating.kt` 提供
`Modifier.overScrollVertical(scrollBehavior)`，把过滚位移回写进 `state.overscrollOffset`。

判定与粘滞（`rememberIsContentScrolled`）：
- 阈值对齐 Mishka：`contentOffset < -1f`、`overscrollOffset < -1f`
  （负值才是向上过滚；用 `!= 0f` 会把下拉也算进去）
- **粘滞**：过滚向上 → `sticky = true`；过滚向下（> 1f，用户往回拉）→ 复位；
  只有「长列表确实滚过」时才在回到顶部时复位。短页面 `contentOffset` 从没到过 `-1f`，
  这条不触发 → 上滑一次就稳定浮起
- 性能：`snapshotFlow` + `distinctUntilChanged` 后**只在布尔翻转时**写一次
  `mutableStateOf`，一次手势最多重组 2 次

**不能**用 `listState.canScrollBackward`（内容不足一屏时恒为 false），
也**不能**恒传 `true`（那会让按钮静止时也带玻璃底，像「常驻悬浮」）。

### 7.9.1 横屏挖孔 inset

**根因**：Miuix `Scaffold` 的 `contentWindowInsets` 本来就包含
`systemBars ∪ displayCutout`，且已 exclude 掉祖先消费过的部分；
但页面只取 `calculateTopPadding()` / `calculateBottomPadding()`，
把 `start` / `end` 直接丢掉了 → 横屏时内容压到挖孔下。

**修法**：`core/ui/.../HorizontalCutoutInsets.kt` 提供
`rememberHorizontalCutoutInsets()` = `displayCutout ∪ navigationBars` 的
`.only(Horizontal)`（对齐 Mishka `LiquidGlassNavigationBar` 396~398 行）。

- 不判横屏、不写死 dp —— 竖屏时左右分量恒为 0，天然空操作
- 用 `contentPadding` 的 `calculateStartPadding(layoutDirection)` 而非 modifier padding：
  底色仍铺满全宽，缺口下不留白条
- 宽屏 Rail 时 `reserveRailSpace` 先做缺口让位、再按 `progress` 收窄，顺序固定；
  **Rail 本身不用再加**（它内部 `defaultWindowInsetsPadding` 已做，重复加会双倍）

### 7.9.2 小窗渐进模糊（上一轮的误判已纠正）

v2.2 曾判断「`GlassTopAppBar` 的 `coveredHeight` 用 systemBars + 常量，
窗口变矮时 band 裁剪轮廓脱钩」，并因此在多窗口下关闭了 `progressiveBlur`。**这是错的。**

复核 rc06 源码：本项目所有页面都走 `expandable = true` + 传 `scrollBehavior` 的分支，
该分支的 `coveredHeight = height + heightOffsetLimit - heightOffset`，
**跟随顶栏自身高度**，与窗口高度无关（只有 else 分支才用 `topInsets`，且仍以 `height` 为下界）。
真正裁 band 的 `layoutLayerBlock`（`clip = true`）与 `SharpBandOverlay` 的 `clipRect`
都严格等于 band 自身矩形，不会越界。

所以 v2.3 **删掉了多窗口门控**，普通分屏/小窗恢复渐进模糊。
仅保留 `screenHeightDp < 200` 的极端小窗兜底（普通分屏 ≥340dp 不命中）。

### 7.10 宽屏：GlassNavigationRail

断点 `screenWidthDp >= 600`。用 `screenWidthDp` 而非「约束宽度 ÷ LocalDensity」，
因为界面缩放会改 `LocalDensity`，会让断点随缩放漂移。

内容留白通过 `Modifier.reserveRailSpace(railState)`：
- 在 **`Modifier.layout {}` 的测量阶段**读 `railState.progress`
- 收窄 `(Margin + ExpandedWidth) × progress` = 262dp × progress 并右移同距离
- **必须排在 `.fillMaxSize()` 之前**（否则约束被固定，收窄失效）
- 在组合阶段读 `progress` 会导致 morph 期间 4 个 Tab 页整树重组

Rail 放在 content 槽背景 Box 之后（绘制在 pager 之上），且在
`layerBackdrop(backdrop)` 录制层**之外**（否则玻璃采样玻璃出脏边）。

宽屏不用 iOS 风格底栏 —— Rail 只有 Glass 一种形态。

### 7.11 返回手势：两套独立机制

| 名称 | 开关 | 机制 |
|---|---|---|
| **预测性返回手势** | `predictiveBack` | 系统级 `ApplicationInfo.isOnBackInvokedCallbackEnabled()` |
| **横移返回手势** | `edgeBackGesture` | Miuix `NavSwipeDirection`（纯 Compose） |

**预测性返回必须是系统级开关，改 Compose state 没用**：

`android:enableOnBackInvokedCallback` 是编译期写死的，系统在
`handleBindApplication` 阶段读一次就固定。所以：

1. **manifest 里刻意不声明**该属性（勿加回来）
2. `OmniApp.onCreate` 里**同步**（`runBlocking + withTimeoutOrNull(500ms)`）读设置，
   调 `PredictiveBackSwitch.apply(applicationInfo, enabled)`
3. 切换时改 `ApplicationInfo` 后必须 `recreate()` —— 只改不重建，系统侧缓存不刷新

**必须用 `HiddenApiBypass`**（`org.lsposed.hiddenapibypass:6.2`）：
`setEnableOnBackInvokedCallback` 是 `@SystemApi`，不开豁免会抛
`NoSuchMethodException`，反射静默失败 —— 这就是「开关是摆设」的真正原因。

只豁免 setter + getter 两个签名，不放开整个 `ApplicationInfo` 类。
**R8 必须保留 `org.lsposed.hiddenapibypass.Helper$*`**（靠 Unsafe 反射写方法签名，被裁就静默失效）。

改完要做**回读校验** `isOnBackInvokedCallbackEnabled()` —— invoke 没抛异常
≠ 真的改掉了（个别 ROM setter 是空实现）。失败必须 Toast 告知，不能静默。

`NavigationBackHandler` **始终注册**（只要 `canGoBack`）：系统是否派发由
`ApplicationInfo` 决定，不注册反而会让返回事件无人处理而退出应用。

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

### 9.1 README.md 更新规则（**只在新增功能时更新**）

README 面向使用者，只在**功能面发生变化**时才改：

- ✅ **要更新**：新增一个下载平台、新增一种转换目标格式、新增一个功能模块
  （例如将来加入「批量下载」「订阅」这类新能力）
- ❌ **不更新**：修 bug、调 UI、改依赖版本、重构代码、优化体积、改构建方式

换句话说：**当前 README 描述的是「下载 + 转换」这两个功能集合。
只有当第三个功能出现时，才需要动它。**

例外：仓库地址、许可证、项目结构这类**会让 README 内容失真**的元信息变更，随对应变更一起改。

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
