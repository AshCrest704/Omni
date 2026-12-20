# 09 优化决策记录

基线：`main@e620fb1`。分支 `opt/audit-optimization`。分级：P0 正确性/安全 > P1 明显瓶颈 > P2 维护/低风险清理。
字段：问题 / 位置 / 现状 / 方案 / 体积收益 / 性能影响 / 风险 / 测试 / 结果。

| 编号 | 级别 | 问题 | 位置 | 方案 | 体积收益 | 性能影响 | 风险 | 测试 | 结果 |
|---|---|---|---|---|---|---|---|---|---|
| O-01 | P0 | 转换进度写风暴 + 晚到进度覆盖终态 | ConvertManager / Daos | conflated StateFlow + 200ms 节流 + `updateProgressIfRunning` | 0 | 大幅减少 UPDATE 次数与协程 | 低（多写一次终态 100） | JVM 编译；设备 41 测试；未做 UPDATE 计数实测 | **已实施** |
| O-02 | P0 | 下载暂存泄漏 | DownloadManager | 失败/取消/删除清暂存 + 启动孤儿清理 | 磁盘空间 | 少量 IO（仅启动/删除时） | PAUSED 保留；只动 `omni_download` | 设备测试通过；未做断点续传实机回归 | **已实施** |
| O-03 | P1 | 复制失败残留半成品 | TextFormat / ArchiveEngine / Doc | catch 删除 | 磁盘空间 | 无 | 极低 | 编译/单测 | **已实施** |
| O-04 | P1 | HEIF 临时文件/Codec/Muxer 泄漏 | HeifConverter | catch 删文件；configure 入 try；mux.release | 磁盘/句柄 | 无 | 低 | 编译/单测；未跑 HEIF 转换 | **已实施** |
| O-05 | P1 | 解析缓存只增不减 | Daos / HomeViewModel | 过期删除 | DB 体积 | 无 | 极低 | 编译/单测 | **已实施** |
| O-06 | P2 | 冷启动重复恢复下载 | OmniApp | 删除重复调用，只保留 start() 的恢复 | 0 | 少一轮 DB 读写/调度 | 低；开机广播路径不变 | 设备启动正常 | **已实施** |
| O-07 | P2 | 首页缓存 JSON 在主线程 | HomeViewModel | withContext(Default) | 0 | 主线程减负 | 极低 | 编译/单测 | **已实施** |
| O-08 | P2 | 6 处冗余 withContext(Main) | Download/ConvertViewModel | 直接回调 | 0 | 微 | 极低（viewModelScope 即 Main.immediate） | 编译 | **已实施** |
| O-09 | P2 | Modifier 冗余 | CommonComponents | `Modifier.size(size)` | 0 | 微 | 极低 | 编译 | **已实施** |
| O-10 | P2 | 冗余依赖声明 | 4 个 build.gradle.kts | 见 02 | release 0（3.4KB 含其他改动）；debug −8.34MB | 无 | 低（编译+全部测试通过） | JVM 267 / 设备 41 | **已实施** |
| O-11 | P3 | 死代码/断线设置 | 见 04 | 删除 | 极微（DEX +920B 净增） | 无 | 低 | 编译/单测 | **已实施** |
| O-12 | P3 | 已跟踪 pycache | tools/ | 删除 + gitignore | 很小 | 无 | 无 | — | **已实施** |
| O-13 | P1 | 下载进度 → 整页重组 | DownloadManager / DownloadViewModel / DownloadScreen | 每任务独立 StateFlow / 节流 | 0 | 中~大（需实测） | 中（涉及 UI 状态结构） | 未做 | **未实施（后续）** |
| O-14 | P1 | AudioTranscoder 整轨 PCM 在内存 | AudioTranscoder | 流式改造 | 0 | 内存峰值大降 | 中~高（MediaCodec 管线） | 未做 | **未实施（后续）** |
| O-15 | P1 | 进程被杀后转换临时文件/DB RUNNING 对账 | ConvertManager / OmniApp | 启动清理 + 回收 | 磁盘 | 少量 IO | 中（需区分活动任务） | 未做 | **未实施（后续）** |
| O-16 | P2 | SettingsRepository 重复收集（11 个 Eagerly） | MainActivity / SettingsRepository | 单一 StateFlow | 0 | 少协程/重复映射 | 中（涉及主题等状态） | 未做 | **未实施（后续）** |
| O-17 | P2 | Coil 默认配置无显式上限 | OmniApp | ImageLoaderFactory | 0 | 可控 | 中（图片行为） | 未做 | **未实施（后续）** |
| O-18 | P2 | 关于页主线程取图标 | AboutScreen | produceState+IO | 0 | 主线程减负 | 低 | 未做 | **未实施（后续）** |
| O-19 | P2 | 终态记录无清理 | Daos/Managers | 保留策略 | DB | 0 | 中（需产品确认） | 未做 | **未实施（后续）** |
| O-20 | P2 | 下载扇出 16×16 | DownloadManager | 全局 semaphore | 0 | 可能降吞吐 | 中 | 未做 | **未实施（先测再定）** |
| O-21 | 体积 | 裁剪 FFmpeg | CI AAR | — | 可能最大 | — | 高（功能回归风险） | 未做 | **未实施（禁止未审计裁剪）** |
| O-22 | 体积 | 收紧 ProGuard 宽 keep/dontwarn | proguard-rules.pro | 逐项删 | 小 | 0 | 高（需 R8 全链路回归） | 未做 | **未实施（记录候选）** |
| O-23 | 体积 | Rust opt-level 调优 | Cargo.toml | — | 数十 KB 级 | 需复测 | 低 | 未做 | **未实施** |

## 关键取舍

1. **优先级排序**：先做 P0（数据正确性/资源泄漏），再 P1 存储泄漏，再做零风险的清理；P1/P2 中需要大改
   或缺少实测手段的（下载重组、PCM 流式、缓存策略）列入后续，避免在没有验证能力时引入回归。
2. **体积优化如实汇报**：release 只降 0.018%，不夸大。Debug 的 12.56% 来自 ui-tooling 删除，明确标注
   「只影响 debug」。
3. **不删测试**：本分支未删除任何测试断言（JVM 267 / Rust 49 / 设备 41 全部保留并通过）。
4. **不动 R8/ProGuard 现有配置**：R8 已正确开启；改动规则需真机 release 全链路回归，本轮无法充分验证。
