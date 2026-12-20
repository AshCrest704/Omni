# 05 文件合并与架构整合评估

审计结论：**本轮不做 UI/大模块的物理合并**；只做不改变边界的去重与清理（见 03/04）。

## 评估过的候选项与结论

| 候选 | 结论 | 原因 |
|---|---|---|
| `DownloadScreen.TaskCard` 与 `ConvertRecordsScreen.RecordCard` | 不合并 | 同构但视觉/交互已分化；合并需大量像素级验收；已有注释记录「抄而不是共用」的有意选择 |
| `DownloadScreen.EmptyState` / `ConvertRecordsScreen.EmptyRecords` | 不合并 | 字体角色、间距不同，属设计规范差异 |
| `ConvertScreen.SourceThumbnail` / RecordCard 的 startAction | 暂不合并 | 角标/图标尺寸不同（22/14 vs 20/12dp），需 UI 验收 |
| `StorageWriter` 与 `MediaStoreWriter` | 暂不合并 | 安全边界与回滚语义不同，需专项设计与测试 |
| `Urls.normalize` 与 `Urls.withScheme` 内部复用 | 候选（小改，未做） | 空串行为不同，需保持 |
| 抽取 `ConvertNaming` / `CacheCopy` / `MarkupEscape` 小工具 | 候选（未做） | 属机械提取，需逐调用点测试；本轮优先做收益更高的性能/存储修复 |
| 合并 `core` 的多个小文件为「巨型文件」 | 明确不做 | 任务书禁止为减少文件数造巨型文件；现有文件普遍 100–500 行，职责单一 |

## 现有 4 模块结构判断

- `:app`（901 行 Kotlin）、`:core`（最大）、`:parser`、`:feature` 的拆分清晰、无循环依赖；
  `build-logic` 已不存在。**不建议合并模块**（会增加耦合、拖慢增量编译）。

## 结论

- 文件数量与职责匹配；没有发现「过度拆分且无独立职责」的成组文件需要物理合并。
- 真正值得做的是**在现有文件内部**消除重复实现（见 03），以及继续清理零引用代码（见 04）。
