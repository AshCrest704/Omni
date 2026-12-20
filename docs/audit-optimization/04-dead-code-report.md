# 04 死代码审计

## 本次已删除（证据充分）

| 类别 | 项 | 依据 |
|---|---|---|
| 未使用常量 | `ParseSupport.DEFAULT_MARKERS` | 生产/测试 0 引用（实际使用 ROUTER_MARKERS / SSR_HYDRATED_MARKERS） |
| 未使用常量 | `DataConverter.SUPPORTED`、`SubtitleConverter.SUPPORTED`、`ArchiveConverter.SUPPORTED` | 全仓 0 引用 |
| 未使用函数 | `TargetFormat.targetsFor(kind)` | 0 引用；UI 用 `ConvertViewModel.targetsFor(source)` |
| 断线设置 | `OmniSettings.pagerInterceptionMode` / `convertKeepSource` / `convertConcurrency` + `Keys.PAGER_MODE` / `CONVERT_KEEP_SOURCE` / `CONVERT_CONCURRENCY` | 只被读取映射进模型，无 setter/UI/消费者；旧偏好被忽略，无迁移需求 |
| 重复代码 | 小红书的 `UNDEFINED_VALUE` / `UNDEFINED_ARRAY` 正则与两次 `.replace` | `sanitizeJson` 已做同样替换 |
| 生成物 | `tools/__pycache__/convert_axml.cpython-312.pyc`（曾被跟踪） | 生成文件不应入库 |

## 历史轮次已删除（本任务前，仍记录于此）

- `AppResult.kt` 整文件 + `AppResultTest`；`AppError` 工厂函数；`HtmlMarkdown.htmlToMarkdown/htmlToText/unescape`；
  `SmartScheduling.shouldParallelize`；`Formats.eta`；`Urls.stripQuery`；`OmniNative.echo` + Rust `nativeEcho`；
  `TargetCard` Composable；`WebCaptureProgress` 整条状态链；`PaletteStyleOption`/`DownloaderKind`/`QualityPreference`；
  `HttpResponse.finalUrl`；`PlatformCookieJar.clear()/put()`；`error::describe`；`build-logic` 空模块等。

## 仅测试使用 / 待产品确认（本次未删）

- `Formats.percent`、`DeviceIdentity.hasCodeName`、`QualityLabel.dimension/frameRate/describe`、`ConvertPaths` 中多数成员 —— 生产 0 引用，仅测试。
- `OmniNative.sha256(File)/nativeVersion/sha256(ParcelFileDescriptor)` 与 Rust `hash.rs` 整链 —— 目前只被 instrumented 测试使用（阶段 1 的能力，保留）。
- 未使用的 public API：`DouyinUrlResolver.Outcome.isSuccess`、`DouyinCaptureOutcome.isSuccess`、`OmniNative.sha256(ParcelFileDescriptor)`。
- **只写不读的 DB/模型字段**（不删，删列需要 DB 升级迁移）：`download_tasks.speedBytesPerSec`、`retryCount`；
  `parse_cache.platform`；`convert_tasks.sourceMime`；`MediaInfo.musicTitle/publishTimeMs/extras` 多数 key。
- 设置页的 `notifyProgress` / `notifyResult` 开关：UI 可改但通知服务不读 —— 属产品功能，**未静默删除**。
- `SettingsViewModel.memoryTier` + `MemoryInfo.MemoryTier` + `MemoryInfoReader`：只写不读，可删，属于低优先清理（未做）。
- `DataConverter` 的 `currentPath` 只写局部 + `@Suppress("UNUSED_EXPRESSION")`；`FfmpegConverter.addImageEncodeArgs(probe)` 未用参数；
  `FfmpegConverter` 中 `TargetFormat.AVIF` 重复分支 —— 小清理候选（未做）。
- Rust `data/mod.rs` 的 `pub use` 再导出无消费者；`json.rs::write_json` 仅测试使用。

## 明确不能删（框架/反射/回退）

- Hilt `@Provides/@Binds`、Android 生命周期回调（Application/Activity/Service/Receiver/WebViewClient）、
  OkHttp `CookieJar`/`Callback` 回调、Compose 入口、JUnit 注解。
- JNI：`OmniNative.nativeXxx` 与 Rust `Java_..._OmniNative_*` 导出名、ABI 版本、错误码、上限常量（跨语言契约）。
- Kotlin 回退路径（字节码层与 Rust 同能力，属设计选择）。
- `@Suppress("DEPRECATION")` 的 `overridePendingTransition`、`WebView.databaseEnabled` 仍有用。
- `appcompat`、`room-ktx`、`coil-video`、`lifecycle-viewmodel-compose` 等「表面无直接 import 但实际需要」的依赖。

## 扫描结论

- `@Deprecated` 声明 0 处；`TODO/FIXME/HACK` 0 处；未使用 import 0 处；调试残留 0 处。
- 注释掉的旧代码：仅 MainActivity KDoc 中的示例，不是废弃代码。
