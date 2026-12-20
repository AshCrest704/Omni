# 08 安装后存储空间与临时文件审计

## 基线（release 183，安装于模拟器后测量）

| 目录/项 | 大小 |
|---|---:|
| 应用代码目录 `/data/app/.../com.ashcrest.omni-*/` | 44 396 KB（约 43.4 MB） |
| ├ base.apk | 18 288 KB |
| └ lib/arm64（解压出的 .so） | 26 092 KB |
| 数据目录 `/data/data/com.ashcrest.omni/` | 340 KB |
| ├ cache | 192 KB（安装后首次启动，含 oat_primary 等） |
| ├ files | 40 KB |
| ├ databases（omni.db 40 KB + shm 32 KB + wal 0） | 92 KB |
| └ code_cache | 8 KB |

优化后（release 184，同一模拟器，多次启动后测量）：

| 项 | 值 |
|---|---:|
| 代码目录 | 44 392 KB |
| base.apk | 18 284 KB |
| lib/arm64 | 26 092 KB |
| 数据目录 | 656 KB（cache 508 KB / files 40 / databases 92） |

> 数据目录的增加来自启动后正常使用（图片/解析写入 cache），不是本次改动引入的回归；两次测量时机不同，不可直接比较。

## 临时文件创建点与清理时机（审计）

| 位置 | 文件 | 清理时机（优化后） |
|---|---|---|
| DownloadManager | `cacheDir/omni_download/<base>.part` | 成功发布后删；失败/取消/删除任务后删；启动时孤儿清理 |
| ResumableTransfer | `<base>.part.partN` | 合并成功后删；失败/取消/删除任务后由 `deleteTempFiles` 清；启动孤儿清理；PAUSED 保留（断点续传） |
| ImageFormatNormalizer | `<base>.jpg` | 成功发布后删；失败分支删；启动孤儿清理 |
| TextFormatConverter | `cacheDir/conv-*.ext`、`src-*` | finally 删除；复制失败时 catch 内删除 |
| ArchiveConverterEngine | `arc-*/`、`arc-out-*`、`arc-src-*` | finally 删除（含递归）；复制失败 catch 内删除 |
| DocConverter | `doc-src-*.pdf` | finally 删除；复制失败 catch 内删除 |
| AudioTranscoder | `omni_audio_*` | finally 删除（正常路径）；整轨 PCM 内存问题未改（见 06） |
| MuxerConverter | `omni_mux_*` | finally 删除 |
| HeifConverter | `heif-*` | 第二段 finally 删除；**新增**第一段失败 catch 删除 |
| FfmpegRunner | `omni_convert/out_*` | FfmpegConverter finally 删除 |

## 本次已修复的存储问题

- 下载暂存泄漏（失败/取消/删除/进程被杀遗留）→ 清理逻辑 + 启动孤儿扫描（见 06 P0-2）。
- 转换器复制失败残留（3 处）→ catch 内删除（P1-3）。
- HeifConverter 临时文件与 MediaCodec/MediaMuxer 未释放（P1-4）。
- 解析缓存过期行不删除 → `deleteOlderThan`（P1-2）。

## 未实施项（后续）

- **进程被杀后**：转换器中间文件（`conv-*`、`arc-*`、`heif-*`、`omni_audio_*`、`omni_mux_*`、`omni_convert/out_*`）
  及 DB 中 `RUNNING/QUEUED` 转换任务无启动对账（P1-6）。当前依赖 Android 系统对 `cacheDir` 的自行清理。
- **AudioTranscoder 整轨 PCM 常驻内存**（P1-5）——属内存峰值问题，需流式改造。
- **缓存上限/过期**：Coil 使用默认 LRU（无项目级磁盘上限）；ParseCache 只做 TTL 清理；无统一缓存清理入口。
- **终态记录裁剪**：download_tasks / convert_tasks 终态记录没有自动清理（P2-7）。
- **Room 冗余列**（speedBytesPerSec、retryCount、parse_cache.platform、convert_tasks.sourceMime）——
  需 DB 版本升级与迁移，本轮保留。

## 不可违反的原则（已遵守）

- 不删除用户下载文件、不删除用户设置/历史记录。
- PAUSED 任务的 `.part` 保留 → 断点续传不受影响。
- 只清理 `omni_download/` 中不属于活动任务的临时文件，不触碰 Coil 的 `image_cache`。
- 清理在 IO 协程 / 启动恢复路径执行，不在主线程做文件遍历。
