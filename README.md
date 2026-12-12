# Omni

全能媒体下载与转换。Kotlin + Jetpack Compose + Miuix（HyperOS / MIUIX OS4 Glass UI）。

- **包名**：`com.ashcrest.omni`
- **minSdk 36 / targetSdk 37 / compileSdk 37.2**
- **仅 arm64-v8a**
- **版本**：1.0.0（versionCode 每次构建 +1）

完整规格见 [PROMPT.md](PROMPT.md)。

---

## 构建

```powershell
$env:GRADLE_USER_HOME = "D:\Android\DevelopmentEnvironment\gradle-home"
$env:JAVA_HOME = "D:\Android\DevelopmentEnvironment\jdk\25"

# 调试包 → D:\Android\Apk\Debug\Omni-1.0.0(N)-debug.apk
.\gradlew.bat :app:assembleDebug

# 正式包 → D:\Android\Apk\Release\Omni-1.0.0(N).apk
.\gradlew.bat :app:assembleRelease
```

`assemble*` 成功后自动执行 `publish*Apk`：
复制产物到 `D:\Android\Apk\{Release|Debug}\`、同步到 `历史版本\`、
并回写 `version.properties` 的 `versionCode`。

---

## 功能

### 下载

支持 15 个平台的视频、音频、图集与实况内容：

抖音 · 快手 · 哔哩哔哩 · 小红书 · 微博 · 网易云音乐 · 今日头条 ·
皮皮虾 · 皮皮搞笑 · 最右 · 豆包 · 即梦 · YouTube · X · Instagram

- 可断点续传（Range + ETag 实体校验）
- 智能并发与智能分片
- 落盘前校验媒体头，杜绝「下载到 HTML 登录页」
- 实况内容产出三份：原图 + 视频 + 合成动图
- 后台下载（前台服务 + 常态化进度持久化）

**抖音**：免签名 HTTP 通道已全部关闭，改用 WebView 注入兜底
（契约在 `parser-douyin`，执行器在 `core/downloader/capture`）。
含三层防御识别「验证码动画伪装成视频」。

### 转格式

转换由 **FFmpeg 8.1.9**（LGPL-3.0）+ Android 硬件编解码驱动：

| 大类 | 格式 |
|---|---|
| 视频 | MP4 · MKV · MOV · WebM · TS · GIF · 动态 WebP |
| 音频 | MP3 · M4A · AAC · FLAC · WAV · OGG · OPUS |
| 图片 | JPG · PNG · WebP · PDF |

- 上传后**只显示该类型能转换的目标格式**（mp4 不会出现 PDF）
- 容器互转优先 **remux**（不重编码），1 GB 视频 5 秒完成且画质零损失
- GIF 用 `palettegen` + `paletteuse` 两步滤镜，避免 216 色色带
- SAF 直通，不复制源文件到缓存
- 输出到 `/storage/emulated/0/Omni/格式转换`

**不支持**：AV1 编码（`libaom` 编码极慢，实际不可用）。

### 落盘位置

| 产物 | 实际路径 | UI 展示 |
|---|---|---|
| 下载 | `/storage/emulated/0/Omni/Download/` | `/Omni/Download` |
| 转换 | `/storage/emulated/0/Omni/格式转换/` | `/Omni/格式转换` |

两处都可在设置里改成自定义 SAF 目录。展示时省略 `/storage/emulated/0/` 前缀。

### 智能调度

「智能」模式不是写死的常数，按网络与文件动态决策：

- **并发**：高速网络 4 / Wi-Fi 3 / 5G 2 / 4G 1；大量小文件上调，少量超大文件下调
- **分片**：min(网络建议上限, 文件大小档位)；8 MiB 以下不分片
- 每次调度重新探测网络，避免中途切到移动网络后仍按 Wi-Fi 并发猛拉

---

## 界面

全部基于 **Miuix 0.9.5-rc05 Glass**，无自绘组件。

- 顶栏：`GlassTopAppBar`，左右功能按钮为 `GlassIconButton` 圆形玻璃按钮（无文字）
- 下载页筛选：`GlassSegmentedTabRow`
- 设置下拉：`GlassDropdownPopup`
- 底栏两种风格：**Xiaomi HyperOS**（`GlassNavigationBar`）/ **iOS 液态玻璃**（移植 Mishka）
- 主题默认关闭 Monet 取色；深浅模式用配图卡片选择，配图随 Monet 开关变化
- 预测性返回手势与横移返回手势**独立开关**（前者系统级预览，后者任意位置横滑）

---

## 工具链

| 项 | 版本 |
|---|---|
| Gradle | 9.9.3 |
| AGP | 9.5.3（内置 Kotlin 编译） |
| Kotlin | 2.5.0 |
| KSP | 2.3.15 |
| Hilt | 2.61 |
| Miuix | 0.9.5-rc06 |

> **注意**：Kotlin 2.5.0 下必须显式把 `kotlin-metadata-jvm` 提升到 2.5.0，
> 否则 Hilt 会抛 `Provided Metadata instance has version 2.5.0,
> while maximum supported version is 2.4.0`。
> 详见 [PROMPT.md §0.2](PROMPT.md)。

---

## 结构

```
app/            应用壳、路由、DI 装配
core/
  common/       结果类型、错误模型、格式化、URL 工具
  ui/           Miuix 主题、Glass 骨架、通用组件
  network/      HTTP 客户端矩阵、请求封装、Cookie
  datastore/    设置（DataStore）
  database/     Room 实体与 DAO
  downloader/   下载引擎、调度、前台服务
  converter/    三引擎转换器
  system/       厂商识别、内存压力、保活引导
parser/         15 个平台解析器（每个独立模块）
feature/        首页 / 下载 / 转换 / 设置
```

依赖单向：`app → feature → core/parser`，`parser → parser-core → core`。

---

## 免责声明

本应用仅提供技术工具，不存储、不分发任何内容。
请仅下载您拥有权利或已获授权的内容，并遵守各平台的服务条款。
