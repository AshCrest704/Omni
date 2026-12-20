# 02 架构与依赖审计

## 模块职责与依赖方向

```
app ──▶ core
  ├──▶ parser ──▶ core (api)
  └──▶ feature ──▶ core / parser
```
- `:core` 是事实上的基础层（含 common / database / datastore / network / downloader / converter / ui / native）。
- `:parser` 仅依赖 core 的公共 API（`api(project(":core"))`）与序列化库；不依赖 Android UI。
- `:feature` 是 Compose UI + ViewModel；`app` 组装导航、Hilt 与 Application。
- 无循环依赖。

## 构建关键事实（审计结论）

- **R8 已正确启用**：release `isMinifyEnabled=true` + `isShrinkResources=true` + optimize 默认规则。
  库模块的压缩由 app release 统一完成。无需改动这一块。
- `proguard-rules.pro` 195 行 / 51 条顶层指令（34 keep、13 dontwarn 等）。审计发现部分偏宽：
  `-keep class dagger.hilt.**`、`-keep class javax.inject.**`、`okhttp3.internal.platform.**` 全成员、
  `org.lsposed.hiddenapibypass.**` 全包、`IParser` 实现全成员 keep 等。
  **本次未删改**：这些规则涉及 Hilt/序列化/反射/TLS 全链路，需在真正 R8 的 release 包上逐项回归，
  风险大于可量化的体积收益（见 07 报告：本次所有改动合计只影响 release APK 3.4 KB）。
  已列为后续可做项。
- Rust JNI 的 keep 规则 `-keepclasseswithmembernames class * { native <methods>; }` 必要且充分；
  Kotlin 侧 6 个 `external` 声明在 `OmniNative.kt`，Rust 按 `Java_com_ashcrest_omni_core_common_native_OmniNative_nativeX`
  静态导出，无 `FindClass/RegisterNatives`，不需要额外回调类 keep。
- `gradle.properties`：8 GB 机器下调低堆（2560m/1024m）、parallel/caching 开启、configuration-cache 关闭、
  JDK 路径硬编码（CI 动态替换）。
- `settings.gradle.kts` 仅 include 4 个模块，仓库集中在 settings（`FAIL_ON_PROJECT_REPOS`）。

## 依赖变更（本次，已实施）

| 变更 | 理由 |
|---|---|
| app 删除 `androidx.core.ktx`、`lifecycle-runtime-ktx`、`coil-compose`、`coil-network-okhttp`、`debugImplementation(ui-tooling)` | 源码 0 引用；Coil/Compose 由 core 的 `api` 提供；`ui-tooling` 无 `@Preview` |
| feature 删除 `androidx.core.ktx`、`debugImplementation(ui-tooling)`；新增 `kotlinx-coroutines-android` | 0 引用；feature 使用 `Dispatchers.Main` 但此前靠 app 传递 |
| parser 删除 `androidx.core.ktx`、`okhttp` | 0 import；okhttp 由 core `api` 暴露 |
| core 删除 `material3`、`debugImplementation(ui-tooling)`；`api(timber)` → `implementation(timber)`；新增 `kotlinx-coroutines-android`、`androidx.activity.compose` | 0 引用；下游均自带 Timber；core 用 `ActivityResultContract` 但未声明；core 用 `Dispatchers.Main` |
| 删除已跟踪 `tools/__pycache__/*.pyc`，`.gitignore` 增加 `__pycache__/`、`*.pyc` | 生成物不应入库 |

> 实测：release APK 只降 3.4 KB —— 被删的直接声明本就在 core 的 `api` 传递里，产物不变；
> 但声明更准确（缺的补上、多余的去掉）属于正确的依赖卫生；debug APK 降 8.34 MB 来自 `ui-tooling`。

## 未实施的架构调整（与审计判断一致）

- 不强行合并 UI 同构组件（DownloadScreen.TaskCard / ConvertRecordsScreen.RecordCard）：各自已独立演化，
  合并需统一大量视觉细节与像素验收，风险大于收益。
- 不合并 StorageWriter 与 MediaStoreWriter 的写入逻辑：语义与回滚策略虽相似，但属安全边界，
  需专项设计与测试（本次只记录候选）。
- 不改 `SettingsRepository` 为单一共享 StateFlow（P2-1，见 06）：涉及主题/底栏/首页多处并发
  收集，改动面大，列为后续。
