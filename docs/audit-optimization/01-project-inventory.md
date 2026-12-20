# 01 项目文件清单

审计基线：`main` @ `e620fb1`（工作树干净，versionCode 183）。优化分支 `opt/audit-optimization`。
本报告数据来源于实际扫描（`git`、文件计数、APK zip 解析），非估算。

## 模块

- 根工程 + 4 个 Android 模块：`:app`、`:core`、`:feature`、`:parser`。
- `build-logic` 已在 `7a5bed0` 删除（空构建，无 convention plugin）。
- **实际是 4 个模块，不是任务书描述的 5 个**（文档为旧快照描述）。

## 源码规模（审计时，含 main 源码）

| 模块 | main Kotlin 文件 | 行数 | 测试文件 | res 文件 |
|---|---:|---:|---:|---:|
| app | 8 | 1 673 | 5（androidTest） | 12 |
| core | 106 | 19 776 | 19 | 119 |
| feature | 15 | 6 989 | 0 | 0 |
| parser | 23 | 5 835 | 2 | 0 |

Rust（`core/src/main/rust/src`，9 个文件，2 147 行）：`lib.rs`、`error.rs`、`hash.rs`、`jni_bridge.rs`、`subtitle.rs`、`archive.rs`、`data/{mod,json,jsonl}.rs`。

## 构建配置

- Gradle 9.9.4（wrapper）；AGP 9.5.3；Kotlin 2.5.0；KSP 2.3.16；Hilt 2.61；JDK 25。
- compileSdk 37.2，minSdk 36，targetSdk 37；ABI 仅 `arm64-v8a`。
- release：`isMinifyEnabled=true`、`isShrinkResources=true`、`proguard-android-optimize.txt`；
  debug：`isMinifyEnabled=false`。三者搭配正确，本次未回退。
- `jniLibs.useLegacyPackaging=true`（FFmpegKitNext 要求；.so 压缩进 APK、安装时解压）。
- 依赖版本目录 `gradle/libs.versions.toml`；本地仓库 `third_party/maven` 提供 FFmpegKitNext AAR（不入 git）。

## 文档与残留

- `README.md` 与现状一致（Android 16+ / arm64 / JDK 25 / SDK 37.2 / Kotlin 2.5.0 / Gradle 9.9.4 / Miuix rc06）。
- `PROMPT.md` 有过时内容：写 Kotlin 2.4.21、Miuix rc05、已删除的 Jsoup、`build-logic/`（5 模块）。
  **未改**（属项目规范文档，需维护者确认后再更新）。
- `tools/__pycache__/convert_axml.cpython-312.pyc` 曾被 git 跟踪（已删除并加 `.gitignore`）。
- `build/`、`.gradle/`、`.kotlin/`、`core/src/main/rust/target/`、`third_party/maven/` 均被忽略；
  `.gitignore` 现补充 `__pycache__/`、`*.pyc`。

## 测试

- JVM 单元测试：**267** 个（优化前后一致，0 失败）。
- Rust 单测：**49** 个（cargo test --lib）。
- 设备端 instrumented：**41** 个（JNI 5 + 数据差分 11 + 数据性能 2 + 压缩包 13 + 字幕 10）。
