# Omni Kotlin + Rust 混合架构：迁移记录与后续计划

> 本文档记录开发文档《部分功能向Rust迁移》各阶段的落地情况、实测数据与关键决策。
> 状态：**阶段 0（审计）、阶段 1（基础设施）已完成**；阶段 2 起待实施。

---

## 阶段 0：源码审计（完成）

### 现状基线

- 模块：`app`、`core`、`feature`、`parser`，另有 `build-logic` 与 `third_party/maven`（FFmpegKitNext AAR，不入 git）。
- 构建：Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0 / JDK 25 / minSdk 36 / 仅 `arm64-v8a`。
- Rust 环境：`D:\Android\DevelopmentEnvironment\rust`（rustc/cargo 1.100.1，含 `aarch64-linux-android` target）。
- NDK：`D:\Android\DevelopmentEnvironment\sdk\ndk\30.0.16248370`。

### 发现的关键问题

**1. 数据转换整文件全量内存模型（最高优先级，阶段 2 目标）**

`core/.../engine/DataConverter.kt`：

```kotlin
fun convert(source: File, fromExt: String, toExt: String): String {
    val raw = source.readText(Charsets.UTF_8).removePrefix("\uFEFF")   // 整文件读入
    val root = parse(raw, from)                                         // 完整对象树
    return write(root, to)                                              // 整串拼接
}
```

这正是开发文档 5.3 明确禁止的模式。大 JSON 会直接 OOM。

| 位置 | 问题 | 文档章节 |
|---|---|---|
| `DataConverter.kt:48-54` | 整文件 `readText`，无流式 | 5.3 |
| `DataConverter.kt:38-45` | `Node` 树模型全量常驻 | 5.3 |
| `SubtitleConverter.kt:39` | 同样 `readText` | 8.1 |
| `FontConverter.kt:67` | `readBytes()` 整文件 | 3.2 |
| `DocConverter.kt:417` | `readBytes().toString()` | 3.2 |
| `ArchiveConverter.kt` | 有 `MAX_TOTAL_UNPACKED` / `MAX_ENTRIES` / `safeResolve`，但解压走 Kotlin 流拷贝 | 6 |

**2. 已有的好实现（阶段 2/3 应沿用而非重写）**

- `ArchiveConverter` 的安全防护（Zip Slip 检查、体积/条目上限）已经完整：迁移时须带同样防护。
- `FfmpegRunner` 的进度双通道（StatisticsCallback + 日志解析）工作正常：不在 Rust 迁移范围。

### 性能基线（JVM，20k 行 / 1.15 MB）

| 操作 | Kotlin 基线 |
|---|---|
| json → csv | **123.7 ms/run** |
| jsonl → json | **80.0 ms/run** |

测试：`core/src/test/.../DataConverterBaselineTest.kt`（7 个正确性用例）与
`DataConverterPerfBaselineTest.kt`（性能基线，输出 `[perf]` 行）。
阶段 2 的 Rust 实现必须通过同样的正确性断言，并在同一机器上测出对照数据。

---

## 阶段 1：Native 基础设施（完成）

### 目录归属（遵循文档 4.1，不新建平行模块）

```
core/
├── rust.gradle.kts                     # Cargo 构建集成（Gradle 任务）
└── src/main/
    ├── rust/                           # Rust crate（omni_native）
    │   ├── Cargo.toml / Cargo.lock     # 依赖固定（jni 0.21、sha2 0.10）
    │   └── src/
    │       ├── lib.rs                  # ABI_VERSION / VERSION / 模块声明
    │       ├── error.rs                # 统一错误码
    │       ├── hash.rs                 # 流式 SHA-256（64 KiB 分块）
    │       └── jni_bridge.rs           # JNI 导出（参数校验、fd 接管、catch_unwind）
    └── kotlin/com/ashcrest/omni/core/common/native/
        └── OmniNative.kt               # Kotlin 侧唯一桥接点
app/src/androidTest/.../native/
    └── OmniNativeIntegrationTest.kt    # 设备端 JNI 集成测试（6 用例）
```

### 统一 Native Bridge（文档 4.2）

`OmniNative` 是唯一的 `System.loadLibrary` 入口：

| 能力 | 实现 |
|---|---|
| 统一加载 | 首次访问 `isAvailable` 时 `loadLibrary("omni_native")`，结果缓存，不重复尝试 |
| 版本检查 | 加载后立即比对 `nativeAbiVersion()` 与 `ABI_VERSION`（当前 = 1）；不匹配则 `isAvailable=false` 并给出明确原因 |
| 统一错误码 | `Error.OK/INVALID_ARG/IO/BUFFER_TOO_SMALL/INTERNAL/UNSUPPORTED`，与 `rust/src/error.rs` 一一对应 |
| 统一取消/资源 | fd 由 Kotlin `dup` 后交 Rust，Rust `File::from_raw_fd` 接管并在返回时关闭；`ParcelFileDescriptor.adoptFd` 兜底异常路径 |
| 统一性能统计 | 尚未提供（阶段 2 引入流式管道时一并加入） |
| 失败回退 | `isAvailable == false` 时调用方必须走 Kotlin 实现（非异常路径） |

JNI 边界原则：**只收 fd 与字节数组，不解析 `content://`**（文档 10.2）。
`catch_unwind` 包住每个导出函数，panic 不跨 FFI。

### 构建集成（文档第 12 章）

- `core/rust.gradle.kts` 注册 `:core:buildRustNative` 任务：检查 cargo/NDK → `cargo build --release --target aarch64-linux-android` → 拷贝 `.so` 到 `core/build/rust/jniLibs/arm64-v8a/libomni_native.so`。
- `core/build.gradle.kts` 将上述目录加入 `sourceSets.main.jniLibs.srcDir`，并设 `useLegacyPackaging = true`（与 app 一致）。
- `:core:preBuild` 依赖 `buildRustNative`，所以任何 APK 构建都会自动带上 Rust 产物。
- **工具链查找顺序**：`OMNI_CARGO` → `CARGO_HOME/bin` → `PATH`；NDK：`ANDROID_NDK_HOME`/`ANDROID_NDK_ROOT` → `ANDROID_HOME/ndk/<最高版本>`。
- **Windows 注意事项**：必须选 `.cmd` 的 clang 包装（无扩展名的是 Unix shell 脚本，会报 os error 193）。
- 产物不入库：`.gitignore` 已加 `core/src/main/rust/target/`；`Cargo.lock` **入库**（依赖固定，文档 12.4）。
- CI：`ci.yml` 的 `build` job 增加 `dtolnay/rust-toolchain@stable`（target `aarch64-linux-android`）与 Cargo 缓存，并运行 `cargo test --lib`。

### 设备端验证（真实结果）

| 项 | 结果 |
|---|---|
| Rust 单测 `cargo test --lib` | ✅ 3 passed（空输入、`abc`、1 MiB 流式） |
| Host `cargo build --release --target aarch64-linux-android` | ✅ 332.9 KB `libomni_native.so`，4 个 JNI 符号 |
| Gradle `:core:buildRustNative` | ✅ 自动编出并拷贝 |
| 设备 JNI 集成测试 `:app:connectedDebugAndroidTest` | ✅ **6/6 通过**（0 失败 0 跳过） |
| Release APK 内原生库 | ✅ `lib/arm64-v8a/libomni_native.so` 332.9 KB |
| 本机 `testDebugUnitTest :app:assembleRelease` | ✅ |

JNI 集成测试覆盖：ABI 版本一致、字符串往返（含中文与 emoji）、SHA-256 小文件/大文件/空文件与 JDK `MessageDigest` 一致、输出为小写 hex。

### 关键踩坑（后续阶段注意）

1. **`#[no_mangle]` 在 Rust 1.100 必须写 `#[unsafe(no_mangle)]`**（edition 2024 语法要求）。
2. **Kotlin 属性访问会被 Rust 的 protected/private backing field 遮蔽**：
   `session.returnCode`、`session.output`、`session.sessionId`、`session.mediaInformation`、
   `info.streams`、`stream.codec/width/...` 在 Kotlin 里都**不可直接访问**，必须用 `getReturnCode()`、
   `getOutput()`、`getSessionId()`、`getMediaInformation()`、`getStreams()`、`getCodec()` 等公开方法。
3. **androidTest 放在 `:app` 而不是 `:core`**：:core 是 library，其 androidTest APK 在设备上
   `dlopen` 找不到打包进去的 `.so`；:app 的 androidTest 与正式 APK 走同一安装路径，可正常加载。
4. **模拟器是 x86_64 + arm64 翻译层**：设备 `primaryCpuAbi=arm64-v8a` 且确实能加载 arm64 库，
   但测试仍用 `assumeTrue(OmniNative.isAvailable)` 保护，避免在无翻译层的 x86_64 模拟器上误报失败。

### 阶段 1 未做（留给后续阶段）

- 未把任何现有转换器切到 Rust（按文档：先测量后迁移，且当前只有流式 SHA-256 这一个真实能力）。
- 未做性能统计（阶段 2 引入流式管道时加）。
- 未把 `OmniNative.sha256` 接到 UI 或转换流程（阶段 2 起由具体转换器调用）。

---

## 阶段 2：Rust 流式数据引擎（JSONL ↔ JSON，完成）

### 落地内容

| 文件 | 作用 |
|---|---|
| `core/src/main/rust/src/data/json.rs` | 与 Kotlin `JsonParser` / `JsonWriter` **字节级一致**的解析与序列化 |
| `core/src/main/rust/src/data/jsonl.rs` | JSONL→JSON、JSON→JSONL 的流式实现 |
| `core/src/main/rust/src/data/mod.rs` | 模块导出与统一错误码 |
| `jni_bridge.rs` | 新增 `nativeConvertData(inFd, outFd, toJson, pretty)` |
| `OmniNative.kt` | 新增 `convertData(...)`，fd 所有权约定与 `sha256` 一致 |
| `DataConverter.kt` | 新增 `convertTo(...)`：原生可用走流式，失败自动回退 Kotlin 全量实现 |
| `TextFormatConverter.kt` | `Engine.DATA` 分支改走 `convertTo` |

### 为什么不用 serde_json

Kotlin 的 `JsonWriter` 有自己的固定排版（两空格缩进、`": "` 冒号后空格、
转义只处理 `" \ \n \r \t` 和 `<0x20` 的 `\u00xx` 小写）。用 serde_json 会产生
字节差异，差分测试必然失败。因此手写解析/序列化，逐条对齐：

- 对象保持输入顺序；重复 key **覆盖值但保留首次位置**（`LinkedHashMap` 语义）
- 数字保留原始字面量（`1.50` 不变成 `1.5`）
- `\/` → `/`、`\u0041` → `A`；代理对（emoji）正确合并
- 空对象 `{}` / 空数组 `[]` 保持单行不换行

### 流式实现要点

- **JSONL→JSON**：逐行读取，每行解析后写进输出流；内存只保留单行（上限 32 MiB）
- **JSON→JSONL**：字节级扫描器切出顶层数组的元素边界，逐元素解析输出；
  内存只保留单个元素。扫描器在**元素边界**才压缩缓冲区（早期版本在读取中途
  压缩导致索引失效、越界 panic，已修复并有专门回归测试）
- UTF-8 BOM 剥离、空行跳过、顶层非数组退化为单行输出 —— 均与 Kotlin 一致

### 验证结果（真实设备）

| 项 | 结果 |
|---|---|
| Rust 单测 | ✅ 28 passed（含大输入跨缓冲压缩回归） |
| **差分测试（Rust vs Kotlin）** | ✅ **11/11 通过，输出字节级完全一致** |
| 其中含 1 万条记录的大文件 | ✅ 一致 |
| JNI 集成测试 | ✅ 5/5 通过 |
| 本机 `testDebugUnitTest` | ✅ 242 tests, 0 fail |
| Release APK | ✅ `libomni_native.so` 342.2 KB |

### 性能实测（模拟器 OmniTest17，20k 条 / 1.15 MB）

| 操作 | Kotlin 全量 | Rust 流式 | 加速 |
|---|---|---|---|
| jsonl → json | 2275.9 ms | 676.3 ms | **3.37x** |
| json → jsonl | 708.8 ms | 248.9 ms | **2.85x** |

> 注：模拟器上 JIT 波动较大，早期一轮测得 8.44x。真实设备需再测。
> 性能不是唯一收益 —— 更重要的是内存峰值从「与文件大小同阶」降为
> 「与单条记录同阶」。

---

## 阶段 3 起：后续计划

| 阶段 | 内容 | 首步 |
|---|---|---|
| 3 压缩包 | ZIP/TAR/GZIP 流式解压 + CRC32/SHA-256；**必须保留** Zip Slip/体积上限/条目上限防护 | 评估现有 `ArchiveConverter` 的 `safeResolve` 等逻辑等价移植 |
| 4 Parser | 仅迁移经性能分析确认的热点（HTML 提取/大 JSON 清洗），保持 `ParseResult`/`MediaInfo` 契约与回退 | 先测 15 个 parser 的 CPU 占用 |
| 5 字幕/元数据 | 字幕流式解析；元数据标准化辅助 | 字幕转换已有 `readText` 整读问题 |
| 6 全项目优化 | Kotlin 对象分配、缓冲区复用、下载调度、native 线程池、体积/启动/帧耗时 | — |

每一步都必须：编译成功、相关测试通过、APK 内含预期原生库、性能数据有对照。
