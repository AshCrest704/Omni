# Omni 跨端（KMP）迁移架构设计与分步计划

> 状态：**设计文档，未执行**。当前项目保持 Android-only（`0180af7`）。
> 本文只做架构规划与工作量评估，不含任何已实施的代码改动。
>
> 目标平台假设：Android（现有）、Windows Desktop（Compose Desktop + jpackage）、iOS（Kotlin Multiplatform + Compose Multiplatform）。

---

## 1. 现状基线（调研数据）

### 1.1 代码规模

| 模块 | 源文件 | 行数 |
|---|---:|---:|
| app | 8 | 1,545 |
| core | 118 | 19,487 |
| feature | 15 | 6,896 |
| parser | 22 | 5,323 |
| **合计** | **163** | **33,732** |

其中含约 16 个测试文件（约 2,400 行）。

### 1.2 平台耦合分档

| 分档 | 文件数 | 行数 | 含义 |
|---|---:|---:|---|
| S 强耦合 | 57 | 17,499 | 必须替换或平台特判 |
| M 中耦合 | 53 | 10,096 | 可抽象接口后共享 |
| L 低耦合 | 53 | 9,815 | 可直接搬入 commonMain |

- **S 档代表**：`DownloadForegroundService`、`BootResumeReceiver`、`MediaStoreWriter`、`SystemDownloader`、`WebViewScriptRunner`、`FfmpegRunner`/`FfmpegConverter`、`DocConverter`/`ImageConverter`/`HeifConverter`/`AudioTranscoder`、Room 三件套、DataStore 两件套、`FileFormatIcons`（`R.drawable`）、五大 Screen + `SettingsScreen`/`ThemeSettings`、`MainActivity`/`OmniApp`/`PredictiveBackSwitch`。
- **M 档代表**：16 个平台解析器（KuaishouParser 684、BilibiliParser 402 等）、`IosLiquidGlassNavigationBar`、`liquid/*`、`effect/*`、`ResumableTransfer`/`HttpRangePolicy`/`HttpFetcher`/`HttpClients`（OkHttp）、各 ViewModel、`CommonComponents` 等 Coil 图片组件。
- **L 档代表**：`DataConverter`(848)、`DouyinMapper`(465)、`TargetFormat`(385)、`DouyinWebCaptureScript`(348)、`ArchiveConverter`(326)、`FontConverter`(323)、`ParserRegistry`(289)、`MediaNames`(278)、`DownloadPlanner`(276)、`OmniPaths`(238)、`common/{result,media,text,url}`、各单元测试。

### 1.3 构建栈

| 项 | 值 |
|---|---|
| Gradle | 9.9.4 |
| AGP | 9.5.3 |
| Kotlin | 2.5.0 |
| KSP | 2.3.16（build-logic 内为 2.3.15，**不一致**） |
| Hilt | 2.61 |
| Compose BOM | 2026.12.00 |
| Miuix | 0.9.5-rc06（全部 `-android` 产物） |
| Room / DataStore / OkHttp | 2.8.5 / 1.3.0 / 5.5.1 |
| FFmpegKit | 8.1.9（arm64-v8a 单 ABI，`useLegacyPackaging=true`，+~15MB） |
| JDK 工具链 | app 25 / build-logic 17 / library 21（**不一致**） |

**KMP 现状：零。** 无 `org.jetbrains.kotlin.multiplatform` 插件、无 `commonMain/iosMain/desktopMain`、无 `expect/actual`。Kotlin 编译由 AGP 9 内置提供（根 `build.gradle.kts` 注释），未直接应用 `org.jetbrains.kotlin.android` / `kotlin("jvm")`。

### 1.4 依赖方向

`app → feature → parser → core`，`app → parser/core`，`feature → core/parser`，`parser → core`（`api`）。

当前无环；历史上 `parser-core` 纯数据契约包下沉到 `core` 消除了 `:core ⇄ :parser` 循环（`settings.gradle.kts:38–43` 注释）。

`core` 通过 `api` 暴露 okhttp、datastore-preferences、Compose BOM 与组件、全部 8 个 Miuix `-android` 产物、Coil；`parser` 通过 `api(project(":core"))` 传递。feature/app 因此经传递依赖获得 Android/Miuix/Compose 类型。

### 1.5 UI 层

- 12 个 Composable 文件 / **6,881 行**：app 2 文件（`MainActivity` 462 + `MainShell` 569）、feature 10 文件（`DownloadScreen` 1,202、`HomeScreen` 822、`ConvertRecordsScreen` 804、`ConvertScreen` 743、`ThemeSettings` 644、`AboutScreen` 618、`SettingsScreen` 437、`SettingsScaffold` 379、`SettingsSubScreens` 131、`TransferScreen` 70）。
- Miuix import 221 行 / 91 个唯一符号，对照本地 rc06 参考源码 **均在 commonMain 有对应声明**。
- UI 层 Android 专属密度：`LocalContext` 15 处、`Toast.makeText` 13 处、`ActivityResultContracts` 5 处、`androidx.activity.*` 10 处、`androidx.hilt.*` 9 处、`androidx.lifecycle.*` 15 处、`R.*` 资源引用与 `AndroidView` **0 处**。
- 结论：**Miuix 组件不是迁移障碍**，障碍是 Activity/Context/Intent/Hilt/返回派发/窗口栏/Toast/文件 URI 权限。

### 1.6 AndroidManifest 组件与权限

- app：MainActivity（exported，MAIN/LAUNCHER + SEND text/plain）；权限 INTERNET、ACCESS_NETWORK_STATE、ACCESS_WIFI_STATE、READ_MEDIA_IMAGES/VIDEO/AUDIO、POST_NOTIFICATIONS；`<queries>` 里声明多家厂商图库包名 + 系统 Photo Picker；ROM 适配 meta-data。
- core：`DownloadForegroundService`（dataSync）、`BootResumeReceiver`（BOOT_COMPLETED 等）；权限 FOREGROUND_SERVICE、FOREGROUND_SERVICE_DATA_SYNC、POST_NOTIFICATIONS、WAKE_LOCK、RECEIVE_BOOT_COMPLETED。
- 无 Provider、无 WorkManager。

### 1.7 发布与签名

签名与发布任务硬编码 Windows 路径（`D:/Android/Key/*`、`D:/Android/Apk/*`）与环境变量，按 OS 条件注册。`version.properties` 自增回写（当前 versionCode=172）。CI 用 Secrets 解码签名，产物可安装。

---

## 2. 硬约束

1. **iOS ipa 无法在 Windows 构建**：必须 macOS + Xcode + Apple Developer 签名（证书 + 描述文件，$99/年）。GitHub Actions 的 macOS runner 可承担构建，但签名材料必须作为 Secrets 导入钥匙串；缺签名只能出 simulator/未签名包。
2. **Windows EXE 可行**：Compose Desktop + `jpackage` 可产标准安装包（exe/msi）与免安装 app-image 便携版，但必须在平台层迁移完成后才有意义。
3. **Miuix 组件跨端可用**（见 1.5），但视觉一致性受各平台 blur/shader actual 实现影响，不能假设 Android 效果等价。
4. **无跨端等价物的能力**：预测性返回 HiddenApiBypass、SAF 永久 URI 权限、系统分享 Intent chooser、前台服务/开机广播、WebView 抓取降级、Monet 壁纸取色、系统栏图标颜色。需平台特判或功能裁剪。

---

## 3. 目标架构

```
Omni/
├─ shared/                         # 新：KMP 核心（commonMain 主体）
│  ├─ commonMain/
│  │  ├─ model/                    # 数据模型、Result/Error（L 档直接搬）
│  │  ├─ text/ url/ format/        # Formats、MediaNames、Urls、TargetFormat
│  │  ├─ parser/                   # 16 个平台解析器算法（去 DI 注解即可共享）
│  │  ├─ domain/                   # 下载/转换业务编排（DownloadPlanner 等）
│  │  ├─ ui/                       # 12 个 Composable + core/ui 组件（Miuix common 产物）
│  │  └─ platform/                 # 能力接口（interface，不是 expect）
│  │      PlatformFiles, PlatformSettings, PlatformDatabase,
│  │      PlatformDownloader, PlatformMediaEngine, PlatformSharing,
│  │      PlatformNotifications, PlatformPicker, PlatformClipboard, PlatformToast
│  ├─ androidMain/                 # 上述接口的 Android 实现（复用现有代码）
│  ├─ jvmMain/                     # Desktop 实现（java.io/nio、jpackage）
│  └─ iosMain/                     # iOS 实现（NSFileManager、AVFoundation、URLSession）
│
├─ app-android/                    # 现 app 模块：Activity、Manifest、Hilt Android 入口
├─ app-desktop/                    # 新：Compose Desktop 窗口入口（main.kt）
└─ app-ios/                        # 新：iOS AppDelegate + ComposeUIViewController
```

### 3.1 关键设计取舍

- **接口 + 依赖注入，而非到处 `expect/actual`**：平台能力十几个，接口更利于测试与桌面端桩化；仅极少量编译期类型差异（如文件路径类型）用 `expect/actual`。
- **DI：Hilt → Koin**（纯 KMP）。约 9 处 UI 的 `hiltViewModel()` 与大量 `@Inject`/`@AndroidEntryPoint` 需改。
- **Room → SQLDelight**（3 文件/397 行，迁移量小）。
- **DataStore → MultiplatformSettings**（2 文件/274 行）。
- **OkHttp → Ktor client**（6 文件/1,654 行；协议代码大部分可保留）。
- **Coil → Coil3 KMP**（Coil 3 支持 KMP，但 Android 产物用法需调整）。
- **FFmpegKit-Android 是最大风险**（2 文件/869 行 + native .so）：`-android` 依赖必须替换为多平台方案；iOS 上需另找 Xcode 可用的 FFmpeg 构建。
- **Android-only 能力降级/裁剪**：预测性返回、Intent 分享、SAF 永久授权、通知权限、前台服务、开机广播、WebView 抓取、Monet 壁纸取色、系统栏图标颜色。

---

## 4. 分步计划

| 阶段 | 内容 | 交付物 | 粗估（人日） |
|---|---|---|---|
| **P0 架构底座** | 建 KMP 模块骨架；统一版本目录（KSP 2.3.16/2.3.15 不一致）；统一 JDK 工具链（25/17/21 不一致）；Miuix `-android` 坐标切 common 坐标；接入 Koin | 四端可空编译骨架 | 3–5 |
| **P1 纯逻辑共享** | 53 个低耦合文件（9.8k 行）搬入 commonMain：模型、格式化、URL、解析算法、TargetFormat、DataConverter、单测 | shared 模块 JVM 测试通过 | 5–8 |
| **P2 平台能力抽象** | 定义接口；Android 实现复用现有代码；Desktop/iOS 实现逐个补。重点 DB/Settings/FileSystem/Downloader/MediaEngine | 三端跑通「设置→下载→落盘」闭环 | 12–20 |
| **P3 UI 迁移** | 12 个 Composable（6.9k 行）适配：Activity 外壳、返回派发、ActivityResult→统一 Picker、Toast→统一提示、Hilt→Koin、insets/cutout 平台差异 | 三端 UI 可编译可运行 | 8–16（可运行）/ 15–30（功能对齐） |
| **P4 Windows 出包** | Compose Desktop 入口 + jpackage：标准 EXE 安装包（exe/msi）+ 免安装 app-image 便携版 | 两个 Windows 产物 | 2–4 |
| **P5 iOS 出包** | macOS runner 构建 job、签名 Secrets（证书+描述文件）、Xcode 构建 ipa | 可安装 ipa | 3–6（另需 Apple Developer 账号） |
| **P6 测试与对齐** | 三端功能/视觉/性能回归、平台差异修补 | 稳定版 | 10–20 |

---

## 5. 工作量汇总

| 目标 | 粗估 |
|---|---|
| 三端可运行 | **40–55 人日** |
| 功能接近 Android 现状 | **60–95 人日** |
| 仅 Windows Desktop 可运行 + EXE（不含 iOS） | **30–45 人日** |

误差可能 ±40%。最大不确定项：**P2 的 WebView 抓取与 FFmpeg 跨平台方案**——若无现成 KMP 替代，各可能额外 5–15 人日，或需削减功能。

---

## 6. 可选路线（未决定）

- **A（推荐先做）**：仅 P0 + P1 + P4 的 Windows 可运行 Demo，验证 Miuix 跨端 UI 真能跑起来。约 10–17 人日，风险最低。
- **B**：完整三端规划执行（40–95 人日），每阶段交付后确认再继续。
- **C**：仅保留本文档，暂不迁移（**当前状态**）。

---

## 7. 调研证据与限制

- 调研范围：`D:\Android\Code\Omni` 四个模块全部 `.kt`（排除 build 目录），共 163 文件 / 33,732 行。
- Miuix 组件对照基于本地参考 checkout（`D:\Android\Clone\Reference Project\Miuix`，HEAD `460249f…`）与 rc06 skill 参考表；skill 指定的 pin commit `5c732e1181e5d7d1d19b36fcd1c93fdc6cc5014e` 在本地 git 对象中不存在且 raw fetch 因 ECONNRESET 失败，**精确 pin diff 未验证**。
- 本文所有结论为静态代码分析；未实际编译任何 KMP 目标，未验证 iOS/Desktop 运行时行为。
- 状态：**未执行迁移，未修改任何项目代码**。
