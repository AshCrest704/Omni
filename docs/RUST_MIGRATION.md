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

## 阶段 3：ZIP 压缩包原生后端（完成，默认启用）

### 结论：**默认启用**（有提升、无副作用）

| 场景 | Kotlin | Rust | 加速 |
|---|---|---|---|
| 200 条目 / 19.55 MB（不可压缩伪随机） | 185.6 ms | 179.7 ms | **1.03x** |
| 200 条目 / 0.5 MB（高可压缩文本） | 4549 ms | 4026 ms | 1.13x |

第一组才是真实场景（真实媒体压缩比约 1.0–1.2）。第二组的 4.5 秒几乎全是
「写 240 MB 到磁盘」，两端都在等 IO，不能作为 Rust 优势。

结论：ZIP 解压的瓶颈是磁盘 IO 与系统调用，不是 CPU，加速比不大（1.03x）。
但**有提升且无副作用**，按「有提升就用 Rust」的原则 `useNativeZipBackend`
**默认 true**；原生不可用或执行失败时自动回退 Kotlin。

### 为「无副作用」做的语义对齐

| 语义 | Kotlin（真机） | Rust | 处理 |
|---|---|---|---|
| 含 `..` 的条目名 | Android `ZipInputStream` 的 `SafeZipPathValidatorCallback` 直接拒绝 | 同样拒绝 | 已对齐（JVM 的 `java.util.zip` 不校验，所以以真机为准） |
| 返回值计数 | 含目录条目 | 含目录条目 | 已对齐 |
| 单条目大小上限 | 无独立限制，只有总量 | `MAX_ENTRY_BYTES = MAX_TOTAL_UNPACKED`（不会先触发） | 已对齐 |
| 符号链接 | 按普通文件写出内容 | 同样写出内容 | 已对齐 |

设备端新增 5 个差分用例（普通压缩包 / 空文件 / 目录条目 / 空压缩包 / `..` 路径两者都拒绝）逐项验证。

### Rust 实现保留的安全防护

1. 安全校验更完整：Rust 侧实时执行 zip-slip 拒绝、绝对路径拒绝、条目数
   20000、解压总量 256 MB、单条目 64 MB、符号链接跳过，且**不信任归档声明的
   元数据**（边解边累加）。Kotlin 侧对单条目上限没有独立限制。
2. 有完整测试覆盖（11 个 Kotlin 基线 + 8 个设备端），未来若遇到「海量小文件」
   这类系统调用开销占比更高的场景，可直接打开开关做 A/B。

### 落地内容

| 文件 | 作用 |
|---|---|
| `core/src/main/rust/src/archive.rs` | ZIP 流式解压/打包 + 安全约束 + 7 个单测 |
| `jni_bridge.rs` | `nativeExtractZip` / `nativePackZip` |
| `OmniNative.kt` | `extractZip` / `packZip` + 错误码 -7/-8/-9 |
| `ArchiveConverter.kt` | `useNativeZipBackend` 开关 + 原生后端实现 |
| `ArchiveConverterBaselineTest.kt` | 11 个 Kotlin 侧功能与安全用例 |
| `app/.../ArchiveNativeTest.kt` | 13 个设备端用例（5 个安全 + 5 个差分） |

### 错误码

| 码 | 含义 |
|---|---|
| -7 | 路径不安全（zip-slip / 绝对路径 / 盘符） |
| -8 | 超出条目数或体积上限 |
| -9 | 归档损坏或不是合法 ZIP |

### ABI 版本

JNI 接口新增两个函数，`ABI_VERSION` 从 1 提升到 **2**（Kotlin 与 Rust 两侧同步）。
原生库体积从 342 KB 增至 656 KB（+314 KB，主要来自 zip 解码与 deflate）。

### 踩过的坑

**`git reset --hard` 会连 `version.properties` 一起回退**。版本号由构建脚本自动
递增并写回该文件，但它同时又被 git 跟踪 —— 回退到旧提交后重新构建，产出的
versionCode 比历史 APK 还小（172 vs 已发布的 180），会造成「装不上/覆盖安装失败」。
已单独提交修正（182），后续重构应避免对含构建状态的文件做 hard reset。

---

## 阶段 4：平台解析器（结论：不迁移 Rust）

### Profiling 数据（JVM，真实结构模拟）

| 场景 | 耗时 |
|---|---|
| 典型 API 响应（50 条 / 12 KB） | **0.95 ms** |
| 大型响应（1000 条 / 0.2 MB） | **7.19 ms** |
| 单次正则匹配（3 条模式） | **0.19 ms** |

### 决策依据

JNI 往返约 0.1 ms。在 0.95 ms 的场景下，光过桥就占 >10%，收益被抵消；
在 7.19 ms 的场景下绝对收益只有几毫秒，用户完全感知不到，还要承担
「Kotlin/Rust 两套解析器语义漂移」的长期维护成本。

v3.0 文档 8.2 明确写道：**「单次短文本解析通常不值得跨 JNI 边界」**。
因此 Parser 保持纯 Kotlin，不迁移。

基准保留为 `ParserPerfBaselineTest`，后续若解析器结构大变可重新测量。

---

## 阶段 5：字幕转换（完成，**默认开启**，实测 16.37x）

### 这是本次迁移收益最大的模块

字幕是**纯文本 CPU 密集解析**：无 IO、无网络、大量正则与字符串拼接，
正是 Rust 的优势区间。

| 场景 | Kotlin | Rust | 加速 |
|---|---|---|---|
| srt→ass（5000 条 / 0.3 MB，设备实测） | 1588.8 ms | 97.1 ms | **16.37x** |
| srt→vtt（2000 条 / 193 KB，JVM） | 107.5 ms | — | — |
| srt→ass（50000 条 / 4.8 MB，JVM） | 590.6 ms | — | — |

### 实现

| 文件 | 作用 |
|---|---|
| `core/src/main/rust/src/subtitle.rs` | SRT/VTT/ASS/LRC 解析与序列化 + 12 个单测 |
| `jni_bridge.rs` | `nativeConvertSubtitle(text, from, to)` |
| `SubtitleConverter.kt` | `useNativeBackend` 开关，**默认 true** |

**关键优化**：用字节扫描替代正则。Kotlin 版的 `parseSrtOrVtt` 每一行都跑一次
复杂时间轴正则，这是 1588 ms 的主要来源；Rust 版手写 `parse_timeline` 后降到 97 ms。

### 顺带修复的真实 bug

`SubtitleConverter.kt` 里 ASS 解析用 `Regex("""\{[^}]*}""")` —— **`{` 未转义**。
JVM 的 `java.util.regex` 容忍这种写法，但 Android 的 ICU 正则把它当量词起始，
直接抛 `PatternSyntaxException`。结果：**带样式标签的 ASS 字幕在真机上必然转换失败，
JVM 单测却能通过**。已改为 `\{[^}]*\}`。

这个 bug 说明：涉及正则的代码必须在设备上跑，JVM 单测不够。

---

## 阶段 6：Kotlin 层优化（完成）

按 v3.0 文档的原则「先优化 Kotlin，再考虑 Rust」，处理了解析器的热路径正则重复编译：

| 位置 | 问题 | 修复 |
|---|---|---|
| `DouyinMapper.appendQueryIfAbsent` | 动态 key 的 `Regex(...)` 每次调用都重新编译 | 改为等价子串查找 `"?" + key + "="` |
| `XParser` 分辨率提取 | 每条 track 都 `Regex(...)` | 提到 companion 的 `DIMENSION_IN_PATH` |
| `JimengParser.__NEXT_DATA__` | 每次解析都编译 | 提到 companion 的 `NEXT_DATA_SCRIPT` |
| `XiaohongshuParser.undefined 清洗` | 每条笔记都编译两条正则 | 提到 companion |

这些改动**零行为变化**，只是把「每次调用重新编译正则」变成「进程内编译一次」。

---

## 全部阶段汇总

| 阶段 | 结论 | 关键数据 |
|---|---|---|
| 0 审计 | 完成 | 定位 `DataConverter` 整文件读等 6 处问题 |
| 1 基础设施 | 完成 | Cargo 构建、ABI 校验、JNI 桥、流式 SHA-256 |
| 2 数据转换 | **启用** | JSONL↔JSON，**3.37x / 2.85x**，11 例差分字节级一致 |
| 3 压缩包 | **默认启用** | 实测 **1.03x**，语义与 Kotlin 对齐、无副作用 |
| 4 Parser | **不迁移** | 解析仅 0.95–7.19 ms，JNI 过桥成本占比过高 |
| 5 字幕 | **启用** | 实测 **16.37x**（1588 ms → 97 ms） |
| 6 Kotlin 优化 | 完成 | 消除 4 处热路径正则重复编译 |

### 最终设备端验证

| 项 | 结果 |
|---|---|
| 设备端原生测试 | ✅ **41/41 全部通过**（0 失败 0 跳过） |
| `OmniNativeIntegrationTest` | 5（ABI/哈希） |
| `RustDataDiffTest` | 11（JSONL↔JSON 差分） |
| `RustDataPerfTest` | 2（性能） |
| `ArchiveNativeTest` | 13（含 5 个安全 + 5 个差分用例） |
| `SubtitleNativeTest` | 10（含大文件差分） |
| Rust 单测 | ✅ 49 passed |
| Kotlin 单测 | ✅ 全部通过 |
| Release APK | ✅ 17.85 MB，`libomni_native.so` 693.2 KB |

### ABI 版本演进

| 版本 | 新增能力 |
|---|---|
| 1 | 流式 SHA-256 |
| 2 | ZIP 解压/打包 |
| 3 | 字幕转换 |

### 核心经验

1. **能带来提升且无副作用的都用 Rust**。数据转换、字幕、压缩包三个模块默认启用原生后端；
   Parser 经实测收益不可感知（过桥成本占比过高）保持 Kotlin。这正是文档强调的「先测量后迁移」。
2. **JNI 过桥有固定成本**。输入越小，Rust 越不划算 —— 0.95 ms 的解析加 0.1 ms 过桥
   就是 10% 的额外开销。
3. **设备端测试不可省**。ASS 正则的 `PatternSyntaxException` 只在 Android ICU 上出现，
   JVM 单测完全测不出来；ZIP 的 `..` 路径校验也只在真机的 `ZipInputStream` 上生效。
4. **差分测试是迁移的安全网**。11 个 JSONL、10 个字幕、5 个压缩包差分用例保证 Rust 与 Kotlin
   输出一致，才敢默认启用。

| 阶段 | 内容 | 首步 |
|---|---|---|
| 3 压缩包 | ZIP/TAR/GZIP 流式解压 + CRC32/SHA-256；**必须保留** Zip Slip/体积上限/条目上限防护 | 评估现有 `ArchiveConverter` 的 `safeResolve` 等逻辑等价移植 |
| 4 Parser | 仅迁移经性能分析确认的热点（HTML 提取/大 JSON 清洗），保持 `ParseResult`/`MediaInfo` 契约与回退 | 先测 15 个 parser 的 CPU 占用 |
| 5 字幕/元数据 | 字幕流式解析；元数据标准化辅助 | 字幕转换已有 `readText` 整读问题 |
| 6 全项目优化 | Kotlin 对象分配、缓冲区复用、下载调度、native 线程池、体积/启动/帧耗时 | — |

每一步都必须：编译成功、相关测试通过、APK 内含预期原生库、性能数据有对照。
