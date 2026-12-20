# 11 回归测试报告

环境：Windows；JDK 25；Gradle 9.9.3（CLI）；Android SDK 37.2；NDK 30.0.16248370；Rust 1.100.1；
模拟器 OmniTest17（API 37，x86_64 + arm64 翻译层）。

## 优化后执行结果

| 项 | 结果 |
|---|---|
| `cargo test --manifest-path core/src/main/rust/Cargo.toml --lib` | ✅ 49 passed, 0 failed |
| `:app:compileDebugKotlin` | ✅ BUILD SUCCESSFUL |
| `testDebugUnitTest` | ✅ 267 tests, 0 fail, 0 skip |
| `:app:connectedDebugAndroidTest`（设备） | ✅ **41/41**：OmniNativeIntegrationTest 5、RustDataDiffTest 11、RustDataPerfTest 2、ArchiveNativeTest 13、SubtitleNativeTest 10 |
| `:app:assembleRelease` | ✅ 成功，产出 `Omni-1.0.0(184).apk` |
| `:app:assembleDebug` | ✅ 成功，产出 `Omni-1.0.0(185)-debug.apk` |
| `:app:bundleRelease` | ✅ 成功，`app-release.aab` 20,312,000 B |
| 安装 release 184 到模拟器并冷启动 | ✅ 正常启动（`Status: ok`），多次冷启动成功 |
| 反编译/签名/ABI | 见 13 与 07：仅 arm64-v8a，native 12 个 .so，dex 单文件 |

## 未做 / 无法在本环境做的回归

- **真实设备**：只有模拟器，无真机；网络平台解析（15 个平台）、下载、FFmpeg 全格式转换、MediaCodec
  HEIF 编码等依赖真实网络/硬件的路径**未做端到端回归**。
- **R8 Release 全功能冒烟**：只验证了 release 包能安装并冷启动到首页；Hilt 注入/Compose 页面/序列化/
  Room/JNI 的 release 运行全链路未逐一验证（但本轮**未改动** ProGuard/R8 规则，风险与基线一致）。
- **断点续传**：未在真实多 GB 文件上验证取消/恢复；本次改动只影响「失败/取消/删除/启动孤儿清理」，
  PAUSED 保留 `.part` 的路径未改，逻辑上不破坏续传。
- **HEIF 转换**：模拟器 HEVC 编码器能力有限，未验证 HeifConverter 修改后的成功/失败路径。
- **下载/转换吞吐、CPU、内存峰值、功耗**：未测量。
- **Compose 帧耗时/重组次数**：未测量。

## 风险与回归保障

- 未删除任何测试；未修改任何测试断言。
- 新增 DAO 查询（`updateProgressIfRunning`、`deleteOlderThan`）由 Room 编译期校验 SQL；
  编译通过表示 SQL 可被 Room 正确解析。
- 设备端 41 个原生能力测试全绿，覆盖数据/字幕/压缩包差分与安全用例。
