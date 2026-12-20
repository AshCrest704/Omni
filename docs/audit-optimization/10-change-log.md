# 10 变更日志（分支 `opt/audit-optimization`）

基线 `main@e620fb1`。提交按「性能/存储 → 体积依赖 → 死代码」分组。

## 提交 1 — perf(storage)

`perf(storage): 转换进度节流+终态保护、下载/转换临时文件生命周期修复、解析缓存过期清理、启动去重`

- `ConvertManager.kt`：进度写改为 conflated `MutableStateFlow` + 200ms 节流消费者；
  完成后先写 progress=100 再 `updateFinished`；finally 取消节流器。
- `Daos.kt`：新增 `ConvertTaskDao.updateProgressIfRunning`（`AND status='RUNNING'`）；
  新增 `ParseCacheDao.deleteOlderThan`。
- `DownloadManager.kt`：新增 `tempFilesOf/deleteTempFiles/cleanupOrphanTempFiles`；
  失败/取消（非暂停）删除暂存；`delete()` 后清暂存；`resumeInterrupted()` 清理孤儿暂存。
- `TextFormatConverter.kt` / `ArchiveConverterEngine.kt` / `DocConverter.kt`：`copyToCache` 失败清半成品。
- `HeifConverter.kt`：第一段 try 增加 catch 删除 tempFile；`encodeSingleFrame` 把 configure/create/start
  放入 try，finally 增加 `mux.release()`。
- `HomeViewModel.kt`：过期缓存随手删除；`MediaInfoJson` 编解码移到 `Dispatchers.Default`。
- `OmniApp.kt`：删除与 `DownloadManager.start()` 重复的 `BootResumeReceiver.resumeInterrupted` 调用。
- `DownloadViewModel.kt` / `ConvertViewModel.kt`：去除 6 处 `withContext(Dispatchers.Main)` 包装与无用 import。
- `CommonComponents.kt`：`Modifier.fillMaxWidth().size(size)` → `Modifier.size(size)`。
- `tools/__pycache__/*.pyc` 删除（随本提交入库）。
- `Daos.kt` 增加 `updateProgressIfRunning` 等。

## 提交 2 — build(size)

`build(size): 移除未使用的直接依赖、收紧 core 的 Timber 暴露、补齐 activity/coroutines-android 显式声明`

- `app/build.gradle.kts`：删 core-ktx、lifecycle-runtime-ktx、coil-compose、coil-network-okhttp、debug ui-tooling。
- `feature/build.gradle.kts`：删 core-ktx、debug ui-tooling；加 coroutines-android。
- `parser/build.gradle.kts`：删 core-ktx、okhttp。
- `core/build.gradle.kts`：`api(timber)` → `implementation(timber)`；删 material3、debug ui-tooling；
  加 coroutines-android、activity-compose。
- `.gitignore`：增加 `__pycache__/`、`*.pyc`。

## 提交 3 — chore(dead-code)

`chore(dead-code): 删除零引用默认标记/SUPPORTED/旧 targetsFor、断线设置字段与小红书上重复的 undefined 清洗`

- `ParserRegistry.kt`：删 `DEFAULT_MARKERS`。
- `TargetFormat.kt`：删 `targetsFor(kind)`。
- `DataConverter.kt` / `SubtitleConverter.kt` / `ArchiveConverter.kt`：删零引用 `SUPPORTED`。
- `OmniSettings.kt` / `SettingsRepository.kt`：删 `pagerInterceptionMode`、`convertKeepSource`、
  `convertConcurrency` 及对应 Key/读取。
- `XiaohongshuParser.kt`：删与 `sanitizeJson` 重复的两条 Regex 和 replace。

## 提交 4 — version + docs

- `version.properties`：183 → 185（release 184 + debug 185 构建回写）。
- `docs/audit-optimization/*`：本次审计/优化报告。
- `docs/RUST_MIGRATION.md` 未改（属于上一任务记录）。

> 说明：本分支未合并到 main（任务书要求 push 独立功能分支并开 PR）。
