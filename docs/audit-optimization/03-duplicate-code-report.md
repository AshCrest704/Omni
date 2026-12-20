# 03 重复代码审计

审计方式：全量源码静态审计（Kotlin 152 个文件、Rust 9 个文件），按「同义实现」判定并人工复核。
结论分「本次已合并 / 仍存在但不宜盲合 / 不视为重复」。

## 本次已消除的重复

| 项 | 位置 | 处理 |
|---|---|---|
| 小红书解析：`sanitizeJson` 之后又用两条私有 Regex 做同样的 undefined→null 替换 | `parser/.../XiaohongshuParser.kt` | 删除重复替换及两个常量；`ParseSupport.sanitizeJson` 已覆盖 |
| 死设置字段（读出来无消费者） | `OmniSettings.kt` / `SettingsRepository.kt` | 删除 `pagerInterceptionMode`、`convertKeepSource`、`convertConcurrency` 及对应 Preferences Key（旧数据只是被忽略，无需迁移） |
| 零引用的 `SUPPORTED` 扩展名常量 3 处 | DataConverter / SubtitleConverter / ArchiveConverter | 删除（真源是 `TargetFormat` 枚举） |
| 零引用的 `DEFAULT_MARKERS`（与 ROUTER_MARKERS 重复语义） | ParserRegistry.kt | 删除 |
| 零引用的 `TargetFormat.targetsFor(kind)`（UI 用另一套 `targetsFor(source)`） | TargetFormat.kt | 删除 |

## 已确认存在、但**本次未合并**（理由：需专项测试/风险大于收益）

1. **URL host 匹配四处重复**：`Urls.hostMatchesAny`、`HttpFetcher.isStopHost`、`WebCapturePolicy.isAllowedNavigation`、
   `DouyinParser` 手写后缀匹配。合并需覆盖 `trimEnd('.')`、空 stop 过滤等语义差异。
2. **音频轨 extras key `"音频轨"` 三处**：DownloadPlanner / BilibiliParser / YoutubeParser。应上收为单一常量，
   属「生产者-消费者静默失配」风险点，建议后续做。
3. **转换产物命名** 10 处同构推导：建议抽 `ConvertNaming`（需保留 `tar.gz`、空名 `"document"` 特例）。
4. **URI→cache 复制** 3 份同构（TextFormat/ArchiveEngine/Doc）：本次仅给每处补了失败清理；抽取 helper 留待后续。
5. **HTML/XML 转义两份**：`HtmlMarkdown.escape` 与 `DataConverter` 的 XML escape —— 可抽小工具。
6. **StorageWriter / MediaStoreWriter** 的 MediaStore 写入、SAF 重名、SAF 写文件三处大面积相似 —— 安全边界不同，未合并。
7. **播放地址候选 key 两份**（DouyinMapper.PLAY_ADDR_KEYS / DouyinWebCapture.PLAY_ADDRESS_KEYS）—— 应提到 DouyinConstants。
8. **`MIN_PARALLEL_BYTES` 8 MiB 重复**：NetworkProfile 字面量 vs ChunkPlanner 常量；建议引用常量。
9. **档位排序三份**：BaseParser / PipixFamilyMapper / DouyinMapper 的 `sortByDescending` 同构；可上收 ParseSupport。
10. **下载并发/分片上限 6 / 16 散落三处**（SettingsRepository、DownloadManager、SettingsScreen）—— 建议统一常量。
11. **`MediaNames` 与 `MediaStoreWriter` 的通用二进制 MIME 集合重复**。

## 不视为重复（语义不同，必须保留各自实现）

- Kotlin 与 Rust 的同一能力（JSONL 流式、字幕、ZIP、SHA-256）—— Rust 是快路径、Kotlin 是回退。
- `JsonExt.asInt/asLong` 与 `ParseSupport.int/long`：前者容忍 `"123.5"` 浮点截断，后者不做，合并会改语义。
- `DownloadManager.MAX_CONCURRENCY=16` 与 `ChunkPlanner.MAX_PARTS=16` 数值巧合，语义不同。
- `NetworkProfile` 的 `METERED -> 1` 与 `isConservative` 重叠为防御性分支，行为无害。
- `TaskCard` / `ConvertRecordCard`：UI 结构相似但视觉参数、交互细节已分化，不合成巨型条件组件。

## 数值重复常量候选（待做）

- `MAX_CONCURRENCY=6`（3 处）、`MAX_PARTS=16`（3 处）——建议建立 `DownloadLimits` 常量对象。
- Rust 错误码：`archive.rs`/`subtitle.rs`/`jsonl.rs` 直接写 -7/-8/-9/-10/-11，建议在 `error.rs` 命名常量并统一引用
  （数值与 ABI 不变；Kotlin `OmniNative.Error` 也可补 -6/-10/-11 的可读名）。
