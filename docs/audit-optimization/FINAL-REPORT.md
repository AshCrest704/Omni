# FINAL REPORT — Omni 全项目深度审计与优化

审计基线：`main@e620fb1`（versionCode 183）。工作分支：`opt/audit-optimization`。
报告与数据均为本机实际执行结果；**未测项明确标注，不伪造数据**。

## 1. 原始与优化后结构

- 原始与优化后均为 4 个 Android 模块：`:app`、`:core`、`:feature`、`:parser`（`build-logic` 早已删除）。
- 未创建新项目、未改 applicationId/包名/技术栈、未改 FFmpeg/MediaCodec/Rust 能力。
- 未做文件合并（见 05），仅做内部清理与去重。

## 2. 代码清理与合并清单

- 删除零引用：`DEFAULT_MARKERS`、3 个 `SUPPORTED`、`TargetFormat.targetsFor(kind)`；断线设置
  `pagerInterceptionMode/convertKeepSource/convertConcurrency` + Keys；小红书重复 undefined 清洗。
- 删除已跟踪 `tools/__pycache__/*.pyc`。
- 依赖：删除 9 条未使用直接声明（见 02），`core` 的 Timber 由 api 收为 implementation，补 2 个显式声明。
- 未做物理文件合并（候选见 05）。

## 3. 性能/存储优化（已实施）

- P0：转换进度写风暴 + 终态保护（节流 + `AND status='RUNNING'`）。
- P0：下载暂存泄漏（失败/取消/删除/启动孤儿清理；PAUSED 保留）。
- P1：3 个转换器复制失败残留、Heif 临时文件 + codec/mux release、解析缓存过期清理。
- P2：冷启动重复恢复、首页缓存 JSON 移出主线程、6 处冗余 Main 切换、Modifier 冗余。
- 未实施（后续）：下载进度整页重组、AudioTranscoder 整轨 PCM、进程被杀后对账、SettingsRepository
  单一流、Coil 配置、关于页图标、终态记录裁剪、下载扇出等（见 06/09）。

## 4. 性能数据

| 指标 | 优化前 | 优化后 |
|---|---:|---:|
| 冷启动 TotalTime 中位数（模拟器） | 3845 ms（n=7） | 1990.5 ms（n=6） |
| Rust 数据/字幕/压缩包基准 | 通过 | 通过（未改 Rust） |
| 其他（CPU/内存/帧耗时/功耗） | — | 未测 |

> 模拟器波动大（优化前 3397–8426 ms、优化后含 5678/5838 离群值），冷启动数字仅供参考，需真机复测。

## 5. 体积数据

| 指标 | 优化前 | 优化后 | 差异 |
|---|---:|---:|---:|
| Release APK | 18 719 655 B | 18 716 221 B | −3 434 B（−0.018%） |
| Debug APK | 66 378 823 B | 58 040 255 B | −8 338 568 B（−12.56%，来自删 ui-tooling） |
| AAB | 20 375 381 B | 20 312 000 B | −63 381 B（−0.31%） |
| DEX（release 解压） | 4 827 580 B | 4 828 500 B | +920 B |
| res | 467 502 B | 467 502 B | 0 |
| resources.arsc | 100 356 B | 98 868 B | −1 488 B |
| Native 解压 / 压缩 | 26 637 336 / 13 337 141 B | 26 637 160 / 13 337 003 B | −176 / −138 B |

- 结论：**R8 + 资源压缩原本已充分开启，release 体积本次几乎无变化**；主要的可量化收益是 debug APK 的
  −8.34 MB。未做 FFmpeg 裁剪、未动 ProGuard 规则（理由见 07）。

## 6. 存储数据

- 安装后代码目录：44 396 KB → 44 392 KB；base.apk 18 288 → 18 284 KB；lib/arm64 26 092 KB 不变。
- 数据目录：基线 340 KB（cache 192）；优化后启动数次后 656 KB（cache 508）——测量时机不同，不可直接比较。
- 修复了四类临时文件泄漏；PAUSED 续传与用户文件未受影响；进程被杀残留的启动清理未做（后续）。

## 7. 回归测试

- JVM 267 / Rust 49 / 设备 41 **全部通过**；未删除任何测试。
- Release 184 安装成功、冷启动正常。未做真机，未做 release R8 全链路功能冒烟（本轮未改 R8 规则）。
- 详见 11。

## 8. 构建、Git、CI

- 分支 `opt/audit-optimization`，提交：性能/存储 → 依赖体积 → 死代码 → version+docs。**未改动 main**。
- 已推送分支并创建 PR（CI 结果见 PR）。
- 未执行 `git reset --hard` 等危险操作；未强制覆盖远程主分支。

## 9. 未解决问题（明确列出）

1. release 体积几乎无下降：真正大项是 FFmpeg（26.6 MB 未压缩中约 24.7 MB）；需专项评估组件裁剪与 CI 重编 +
   全格式回归后才可动。
2. release R8 规则的宽 keep/dontwarn 未收窄（需 R8 全链路回归）。
3. 下载实时进度导致的整页重组（P1-1）未改，需 Compose 性能测量工具。
4. AudioTranscoder 整条音轨 PCM 入内存（P1-5）未做流式改造（大文件 OOM 风险仍在）。
5. 进程被杀后的临时文件与转换任务 RUNNING 对账（P1-6）未做。
6. SettingsRepository 重复收集（P2-1）、Coil 配置（P2-4）、About 图标（P2-5）、终态记录裁剪（P2-7）等未做。
7. `notifyProgress/notifyResult` 设置开关无实际消费者，需产品确认后决定接线还是删除。
8. PROMPT.md 有过时版本/模块描述，未擅自更新。
9. 无真机、无 Perfetto/电量测量，性能数据以模拟器冷启动为主，需真机复核。

## 10. 结论

本轮完成了以下**经过验证**的改动：3 个 P0/P1 级存储与正确性修复、3 个 P1 临时文件/缓存修复、4 个 P2 清理、
依赖声明纠偏，以及一批零引用代码清理；全部测试通过，release 安装可启动。
体积方面如实汇报：release 几乎不变，debug −12.56%。**未把未做的优化说成已做，也未把未测的数据写成实测**。
