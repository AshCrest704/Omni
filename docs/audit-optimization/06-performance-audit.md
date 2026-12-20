# 06 运行性能与存储审计

审计方式：源码静态审计 + 设备端实测（模拟器 OmniTest17，API 37，x86_64 + arm64 翻译层；release 包）。
未使用 Perfetto/System Trace 做帧级分析 —— 相关结论按「未实测」标注。

## 已确认并修复的问题（本轮）

| 编号 | 问题 | 位置 | 修复 |
|---|---|---|---|
| P0-1 | 转换进度每个回调都 `scope.launch { dao.updateProgress }`：高频 UPDATE 风暴 + 晚到进度可能把 COMPLETED 改回 RUNNING | ConvertManager.kt、Daos.kt | 进度写 conflated `MutableStateFlow` + 单一消费者每 200ms 落库一次；DAO 新增 `updateProgressIfRunning`（`AND status='RUNNING'`）；完成时先写 100 再写终态；finally 取消节流器 |
| P0-2 | 下载暂存文件只在成功路径删除；失败/取消/删除任务/进程被杀均可能残留 | DownloadManager.kt | 失败/取消（非暂停）删除 `.part/.part.partN/.jpg`；`delete()` 删除任务后清其暂存；`resumeInterrupted()` 启动时清理不属于活动任务的孤儿暂存（PAUSED 保留，断点续传不受影响）；`.jpg` 副本在失败分支同样被清 |
| P1-3 | 三个转换器的 `copyToCache` 在 try 之前调用，复制失败后半成品永久留 cache | TextFormatConverter / ArchiveConverterEngine / DocConverter | 复制失败 catch 中删除半成品并重抛 |
| P1-4 | HeifConverter：第一段 try 失败时 `heif-*` 残留；MediaCodec configure 失败不释放；MediaMuxer 从 `release()` | HeifConverter.kt | 增加 catch 删临时文件；把 configure/createInputSurface/start 放进 try；finally 中 `mux.release()` |
| P1-2 | 解析缓存过期行只忽略不删，parse_cache 无限增长 | Daos.kt、HomeViewModel.kt | 新增 `ParseCacheDao.deleteOlderThan`，读到过期项时清理 |
| P2-6 | 冷启动重复恢复下载（OmniApp 又调用一次 BootResumeReceiver.resumeInterrupted，与 DownloadManager.start 内部恢复并发） | OmniApp.kt | 删除 OmniApp 的额外恢复，只保留 start() 内的一次 |
| P2-3 | 首页解析缓存的 JSON 编解码在主线程做 | HomeViewModel.kt | decodeList/encodeList 移到 `Dispatchers.Default` |
| P2-2 | ViewModel 中 6 处 `withContext(Dispatchers.Main)`（viewModelScope 本就是 Main.immediate） | DownloadViewModel / ConvertViewModel | 去除包装，直接回调；删除无用 import |
| P2-10 | `MediaThumbnail` 内部 `Modifier.fillMaxWidth().size(size)` 冗余 | CommonComponents.kt | 改为 `Modifier.size(size)` |

## 审计发现但**本轮未实施**（记录为后续项）

| 编号 | 问题 | 位置 | 建议 |
|---|---|---|---|
| P1-1 | 下载实时进度每次复制整个 Map，整页 UiState 重新计算 → 所有 TaskCard 重组 | DownloadManager.liveProgress / DownloadViewModel / DownloadScreen | 每任务独立 StateFlow 或 ticker 节流 4–5Hz，复用未变化 TaskUi |
| P1-5 | AudioTranscoder 编码路径 `decodeAllPcm()` 把整条音轨读进内存（长音频可达上 GB） | AudioTranscoder.kt | decoder→encoder 流式；至少把 `tempFile.outputStream()` 改 `.use` |
| P1-6 | 进程被杀后转换临时文件无启动清理；DB 中 RUNNING 行不会对账 | ConvertManager / OmniApp | 启动时按已知前缀清理 cache 并回收 RUNNING/QUEUED 行 |
| P2-1 | MainActivity ShellViewModel 对同一 DataStore 设置流 11 个 Eagerly stateIn；每次设置变更重复映射 ~13 次 | MainActivity / SettingsRepository | SettingsRepository 暴露单一共享 StateFlow |
| P2-4 | Coil 用默认全局配置（无显式内存/磁盘上限、不共享 HttpClients） | OmniApp | 实现 SingletonImageLoader.Factory；onTrimMemory 释放 |
| P2-5 | 关于页在主线程 `loadAppIcon` | AboutScreen | produceState + Dispatchers.IO |
| P2-7 | 终态记录与 clearFinished 无自动/UI 清理（DB 会增长） | Daos / ConvertManager | 明确保留策略（如 90 天终态记录裁剪） |
| P2-8 | `convertConcurrency` 设置实际未被使用（已在本轮作为断线设置删除） | ConvertManager | 原意是转换并发上限；如需可恢复并加 Semaphore |
| P2-9 | 下载峰值扇出（16 任务 × 16 分片） | DownloadManager / ResumableTransfer | 先实测再决定是否加全局并发上限 |

## 未实测项

- Compose 重组次数 / 帧耗时 / 丢帧：未使用 Perfetto 测量，仅静态判断。
- 下载/转换吞吐、CPU、内存峰值：未做长时压测。
- 功耗与温升：未测量。
- 启动耗时有实测（见 12），但模拟器波动大，仅作参考。
