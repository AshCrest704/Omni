# Omni 文件传输（Android ↔ Windows）技术设计与未来开发构想

> 状态：**设计文档，未执行**。
> 传输相关代码已从当前仓库**全部移除**（224）：Android 端的 `core/transfer`、`feature/transfer`、
> JNI 桥 `transfer_bridge.rs`、`shared-rust/transfer` 共享 crate、`transfer_history` 表、
> DataStore 开关、设置页、路由与 Tab 均已删除，本机也不再有传输功能入口。
> 本文档只作为以后重新开发的技术构想与设计参考（与 [KMP_MIGRATION.md](KMP_MIGRATION.md) 同类）。
>
> **为什么移除**：缺少真机 / Windows 双端设备测试条件，也缺少跨端构建（Windows 端桌面 UI）
> 的持续环境；继续维护一套无法端到端验证的传输栈风险大于收益。
> **什么时候重启**：具备 Android 真机 + Windows 测试机、可复现的双端构建与 CI 之后，再按第 12 节分阶段推进。

---

## 1. 目标与非目标

### 目标
- Android ↔ Windows 同一 Wi-Fi / 热点下的**设备到设备直传**，不经过服务器。
- 默认加密（TLS 1.3）、默认先确认再接收、默认不覆盖同名文件。
- 传输过程可校验（每文件 SHA-256），中断后可断点续传。
- 一次可选择多个文件；支持局域网发现、二维码/文本配对码。
- 协议核心用 Rust 实现，Android / Windows 共享同一份，避免两端各写一套协议。

### 非目标（第一版）
- 不做公网中继 / P2P 打洞 / 云同步。
- 不做账号体系，不依赖任何在线服务。
- 不做跨平台账号登录或设备漫游。
- 桌面端第一版只做命令行联调工具，不做完整 GUI（可后续用 Compose Desktop 或 WinUI 3）。

---

## 2. 协议与分块

### 2.1 控制帧（TLS 之上，JSON Lines）

每帧一行 UTF-8 JSON（`<JSON>\n`），单帧上限 **64 KiB**（防恶意对端撑爆内存）。
`protocol` 版本不匹配时拒绝并给出中文原因。

| 帧 | 字段 | 说明 |
|---|---|---|
| `Hello` | `protocol`, `device_id`, `device_name`, `platform` | 连接后第一条消息 |
| `Offer` | `transfer_id`, `file_name`, `size`, `sha256`, `chunk_size?`, `relative_path?` | 发送方提出一次传输 |
| `Accept` | `transfer_id`, `offset` | 接收方同意；`offset` 为续传起点 |
| `Reject` | `transfer_id`, `reason` | 拒绝（含中文原因） |
| `Complete` | `transfer_id` | 发送结束 / 校验通过 |
| `Error` | `message` | 出错 |
| `ManifestRequest` / `Manifest` | `manifest_json` | 阶段 5 目录同步用（App 侧已不需要） |

数据块不走 JSON，而走独立文本块头 + 原始字节：

```text
CHUNK <index> <length>\n
<length 字节原始数据>
```

默认分块大小 **1 MiB**（`DEFAULT_CHUNK_SIZE = 1024 * 1024`），可由 `Offer.chunk_size` 协商。
避免 base64 的 33% 膨胀与额外拷贝。`PROTOCOL_VERSION = 1`。

### 2.2 一次单文件会话

```text
发送方                                      接收方
  |  TLS 握手（服务端证书指纹必须匹配）         |
  | ---- Hello(protocol, device) ------------> |
  | <--- Hello ------------------------------- |
  | ---- Offer(id, name, size, sha256) ------> |
  | <--- Accept(offset) / Reject -------------- |  ← 由调用方确认回调决定
  | ---- CHUNK ...（二进制）------------------> |
  | ---- Complete ----------------------------> |
  | <--- Complete ---------------------------- |
```

### 2.3 校验、暂存与续传
- 接收方写入目标目录内的 `.part` 临时文件，边收边算 SHA-256；收完与 `Offer.sha256` 比对，
  不一致则报错并**不产出成品文件**。
- 校验通过后原子 rename 为最终文件名；失败/取消时清理临时文件。
- `Accept { offset }` 即断点续传：发送方 seek 到 offset，接收方以追加方式写 `.part`。
- 默认**不覆盖同名文件**：目标已存在时 `Reject`，除非显式 `allow_overwrite = true`。
- 文件名做安全校验：拒绝 `/`、`\`、`..`、NUL 等；落盘必须限制在目标目录内（防目录穿越）。
- 取消在**块边界**生效，避免对端收到半块数据。
- 进度通过 Rust 原子量快照 `phase|bytes|total|fileIndex|fileCount`，Kotlin 侧 200ms 轮询；
  多文件会话一次 `accept_session` / `send_many`，单文件被拒不中断整个会话。

---

## 3. 身份、TLS 与配对

### 3.1 设备身份
- 首次启动用 `rcgen` 生成 ECDSA P-256 自签证书（SAN `omni-device`），长期保存在应用私有目录。
- 设备身份用**证书 DER 的 SHA-256 指纹**表示（64 位小写 hex）。
- 私钥只在本地，不打印、不写日志、不进入任何协议消息；`Debug` 输出不含私钥。
- Android 侧 `TransferIdentityStore` 存证书/私钥 PEM，并从磁盘证书重算指纹，避免缓存不一致。

### 3.2 TLS 1.3（rustls 0.23，ring provider）
- **客户端按固定指纹钉扎校验服务端证书**：不校链、不校域名，只比对证书 DER 的 SHA-256
  （常量时间比较）；不匹配直接握手失败。不能用「接受任意证书」。
- 握手签名校验仍交给 rustls 的 `verify_tls12_signature` / `verify_tls13_signature`，
  保证会话本身是真正的密码学握手。
- **服务端强制要求客户端证书**：已配对模式只放行 `trusted_client_fingerprints` 列表内的指纹；
  空列表为配对模式，由上层用户确认决定是否接受。
- 设备核验开关可由用户关闭（仅特殊排障，有中间人风险）；默认开启。

### 3.3 配对码（二维码 / 文本载荷）
```text
omni://pair?v=1&h=<host>&p=<port>&f=<sha256指纹>&n=<设备名>
```
- 设备名做百分号编码（可含中文/空格）；`f` 为 64 位 hex。
- 只放建立连接所需的最小信息，不放整张证书；对端扫码后直接发起连接并钉扎校验。
- 二维码只是带外信道的展示形式：见码即确认身份，不需要额外短码。
- 默认端口 **47811**。

### 3.4 局域网发现（mDNS / DNS-SD）
- 服务类型：`_omni-transfer._tcp.local.`。
- TXT 记录：`v`（协议版本）、`fp`（证书指纹）、`n`（设备名）、`t`（自报设备类型，仅展示用）。
- Android 用 `NsdManager`；Windows 用 `mdns-sd`；同一服务类型。
- **mDNS 只用于发现，绝不作为身份依据**：TXT 的 `fp` 只是「它声称自己是谁」，
  真正建连时必须用 TLS 握手拿到的证书指纹做钉扎比对。
- 设备类型仅用于 UI 选图标：手机 / 折叠屏 / iPhone / 平板 / 电脑等；电视、打印机等不显示。

---

## 4. 权限与平台约束（Android 17+ 的坑，已踩过）

- **`android.permission.ACCESS_LOCAL_NETWORK`**：Android 17（API 37）起是运行时危险权限。
  未授予前系统会用「选择要连接的设备」弹窗拦截，mDNS 与 TCP 直连都拿不到。
  - 只在 `SDK_INT >= 37` 时申请；低版本该权限不存在（`checkSelfPermission` 恒 DENIED）。
  - 不要一进页面就自动申请：只在用户点「搜索 / 开始接收」等明确动作时申请（`withLocalNetwork` 包裹）。
  - 拒绝时提示「需要「本地网络」权限才能收发文件」。
  - 不需要 `NEARBY_WIFI_DEVICES` / 定位权限；用 `NsdManager` 时不需要 `CHANGE_WIFI_MULTICAST_STATE`。
- **`CAMERA`**：仅扫码配对用，只在用户点「扫描」时申请。
- **`QUERY_ALL_PACKAGES`**：仅「发送已安装应用」列表需要（`getInstalledApplications()`），
  并配合 `<queries>` 的 MAIN/LAUNCHER 可见性；其它网络 / 图库查询不需要它。
- **`POST_NOTIFICATIONS`**：前台传输服务通知需要。
- **`FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC`**：接收前台服务（`dataSync` 类型）。
  manifest 里 service 必须写**全限定类名** `com.ashcrest.omni.core.transfer.service.TransferForegroundService`，
  相对写法会解析到错误包名而静默失效。
- 权限必须与真实 API 调用一一对应；没有调用的声明（如 `ACCESS_WIFI_STATE`、`WAKE_LOCK`）要删。
- 若重新引入，需同时把这些权限与 service/query 加回 `app/src/main/AndroidManifest.xml` 与 `core/src/main/AndroidManifest.xml`。

---

## 5. Android 端落盘与数据

### 5.1 落盘
- 接收先写应用私有暂存目录的 `.part` → 校验 → 发布到 MediaStore：
  `Download/Omni/OmniTransfer`（Android 10+ MediaStore，无需存储权限）。
- 发送读取本地文件/URI；发送已安装应用需把 base APK 复制到缓存再传。

### 5.2 设置（DataStore，`OmniSettings`）
| 字段 | 默认 | 说明 |
|---|---|---|
| `transferAllowOverwrite` | `false` | 同名文件自动覆盖（默认拒绝） |
| `transferAutoReceive` | `false` | 后台自动接收（默认关闭；仅信任设备） |
| `transferVerifyFingerprint` | `true` | 连接前核对对端证书指纹 |
| `transferNearbyEnabled` | `true` | 附近设备自动发现 |

> 注：以上字段与对应 DataStore Key 已随功能移除；重新引入时需按新命名重加，并同步 SettingsRepository / SettingsViewModel / SettingsScreen。

### 5.3 传输历史（Room）
原表 `transfer_history`（阶段 3，后随功能删除；数据库 v4→v5 迁移中已 DROP）：
- `taskKey`（PK）、`direction`（send/receive）、`peerFingerprint`、`peerName`、
  `fileName`、`size`、`sha256`、`status`（done/failed/cancelled）、`errorMessage`、
  `createdAt`、`finishedAt`；索引 `finishedAt`。
- 只记录「已发生的事」，不作为实时传输状态源（实时状态在传输会话里）。

---

## 6. 客户端结构（原实现参考，重新开发时的建议）

```text
shared-rust/transfer/                 # 跨平台共享 crate（Android + Windows 同一份）
  src/lib.rs                          # 错误类型、协议版本、默认分块、模块出口
  src/protocol.rs                     # JSON Lines 控制帧 + 版本协商
  src/identity.rs                     # 自签证书身份 + 指纹（rcgen）
  src/tls.rs                          # rustls 配置 + 指纹钉扎 / 双向认证
  src/transfer.rs                     # 分块收发、SHA-256、续传
  src/server.rs                       # 监听 + 一次完整会话 + 文件名安全校验
  src/discovery.rs                    # mDNS 广播 / 发现（mdns-sd）
  src/pairing.rs                      # omni://pair 编解码
  src/progress.rs / group.rs          # 进度快照 / 群发任务进度
  src/sync.rs                         # 目录清单 / diff / 冲突（阶段 5）
  src/bin/omni_transfer_cli.rs        # Windows 联调 CLI
core/src/main/rust/src/transfer_bridge.rs   # JNI 入口（nativeTransfer*）
core/src/main/kotlin/.../core/transfer/     # 身份存储 + 仓库 + mDNS 发现 + 前台服务
feature/src/main/kotlin/.../feature/transfer/  # 传输页 + 各二级页 + ViewModel/Relay
```

### 界面构想（供以后参考）
- 一级页「传输」Tab：顶部分段 `接收文件 / 发送文件`（`GlassSegmentedTabRow` + `HorizontalPager`）。
- 发送页：顶部选择卡片（媒体 / 文件 / 应用 / 剪贴板 / 文本 / 文件夹，支持多选与已选预览）；
  下方附近设备列表；发送按钮与进度；发送来源变更用 BottomSheet / 二级页完成。
- 接收页：本机地址、二维码配对入口（顶栏 `QrCode`）、接收状态与最近接收。
- 二级页：二维码配对（本机配对码 / 二维码图 / 复制 / 扫码 / 粘贴配对码）、
  传输历史、应用选择（长按多选 + 搜索 + 排序 + 过滤）、传输设置、关于。
- 设置项：自动覆盖同名文件 / 后台自动接收 / 附近设备 / 核对设备指纹。
- 顶栏 More 菜单：传输设置、关于。
- 状态：未滚动顶栏展开、内容压顶收起；多选与普通态共用一个顶栏组件。

---

## 7. 分阶段路线图（重新开发时按此推进）

| 阶段 | 内容 | 验收 |
|---|---|---|
| 0 基础 | 共享 crate 骨架 + 身份/协议/TLS 纯逻辑单测；JNI/ABI 版本校验 | `cargo test --lib` 全绿；Android 能加载并校验 ABI |
| 1 最小可用 | 单文件 Android↔Windows（LAN TCP + TLS 1.3 + 指纹钉扎 + 用户确认 + SHA-256 校验 + .part→rename） | 真机 ↔ Windows 3 MiB 随机文件哈希一致、无 .part 残留；错指纹握手失败 |
| 2 配对与发现 | 双向 TLS 身份核验、mDNS 发现（NsdManager / mdns-sd）、配对码 `omni://pair`、二维码生成/扫描 | 同网发现设备；扫码直连；未信任客户端握手失败 |
| 3 多文件与体验 | 多文件会话、实时进度、取消/暂停/续传、设置页（覆盖/自动接收/附近设备/核验）、传输历史（Room）、前台服务与通知 | 多文件逐字节一致；开关生效；历史记录写入/清理 |
| 4 群发 | 一对多并发、按目标隔离进度、逐设备授权 | 3 目标并发各自进度/结果正确 |
| 5 同步与产品化 | 目录清单/差异/冲突预览（默认只预览不执行）、Windows 桌面 UI、性能与体量优化 | 冲突必须人工确认；不静默覆盖/删除 |

### 历史验证记录（2026-12-21 的原型，代码已删除，结论仅作可行性参考）
- Rust 单测 + e2e：29 单测 + 7 端到端（真实 TLS 握手）通过；覆盖协议帧、身份指纹、
  TLS 配置、分块往返、校验失败不产出成品、偏移续传、配对码、进度快照、取消标志。
- Windows→Windows 同机回环：3 MiB 文件经 TLS + 指纹钉扎传输，两端 SHA-256 一致，无 `.part`。
- 错指纹：客户端直接握手失败，接收端零写入。
- Windows→Android（arm64 真机经 `adb forward`）：3 MiB 落盘 MediaStore，sha256sum 与源一致。
- 双向 TLS / mDNS / 多文件 / 群发 / 软链接断点等均有对应实现或单测（`shared` crate 已是完整实现后删除）。

---

## 8. 已知限制与风险

1. **设备与构建环境**：需要 Android 真机 + Windows 机器 + 双端 CI；模拟器/翻译层不能替代真机网络测试（本次移除的直接原因）。
2. **ARM64 only**：APK 仅 arm64-v8a；x86_64 模拟器依赖翻译层。
3. **体积**：加入 rustls / tokio / rcgen / mdns-sd 后 `.so` 约 +1 MB；用 `opt-level="z"` + LTO + strip 控制。
4. **一次一个会话**：`nativeTransferServe` 收完一次即返回；持续监听需另起会话/循环。
5. **进度是会话级**：无分块进度回调到 Kotlin（轮询 200ms）；多目标群发需 per-task 进度表。
6. **权限与 ROM 差异**：Android 17 本地网络权限、厂商图库 MIME/SDK 行为、包可见性都会影响发现/选择器。
7. **mDNS 不可信**：只能当发现提示；身份判定永远以 TLS 指纹为准。
8. **Windows 桌面 UI 未做**：只有 CLI，产品化需另投入。

---

## 9. 重新引入时的清单（从 0 重建）

- 依赖：`rcgen`、`rustls`、`tokio`、`mdns-sd`、`serde/serde_json`（共享 crate）与
  Android 侧 `com.google.zxing:core` / `com.journeyapps:zxing-android-embedded`（二维码）。
- Rust：`shared-rust/transfer` crate + `core/src/main/rust/src/transfer_bridge.rs`，
  `lib.rs` 加 `pub mod transfer_bridge;`；`Cargo.toml` 重新加路径依赖与运行时依赖；
  改 JNI 导出必须同步递增 Kotlin `OmniNative.ABI_VERSION` 与 Rust `lib.rs` 的 `ABI_VERSION`。
- Kotlin：`core/.../core/transfer/`、`feature/.../feature/transfer/` 及对应测试。
- 壳层：
  - `app/.../Route.kt` 增加传输相关路由与 `Destination.TRANSFER`（pager 索引会随枚举顺序变化）；
  - `app/.../MainShell.kt` 底栏恢复第 4 个 Tab（`Address` 图标）与 5 个 `onOpenTransfer*` 回调；
  - `app/.../MainActivity.kt` 注册路由与回调；
  - `feature/.../settings/SettingsScreen.kt` 恢复「文件传输」入口与 `TransferSettingsScreen`；
  - `SettingsViewModel` / `OmniSettings` / `SettingsRepository` 恢复 4 个开关字段与 Key。
- 数据库：`transfer_history` 在 v5 已 DROP；重新引入需升 `DB_VERSION` 并写 `MIGRATION_5_6`
  （CREATE TABLE + INDEX），再注册进 `DatabaseModule`。
- Manifest：加回 `ACCESS_LOCAL_NETWORK`、`CAMERA`、`QUERY_ALL_PACKAGES`、MAIN/LAUNCHER queries 与 TransferForegroundService。
- 验收：必须跑通第 7 节各阶段验收，尤其是**真机 ↔ Windows 实传**；没有实机条件不要合并。

---

## 10. 参考
- 原实现历史：本文件改名前的 `docs/transfer-implementation.md`（git 历史可查，包含 37 节每次迭代的细节）。
- 跨端迁移构想：[KMP_MIGRATION.md](KMP_MIGRATION.md)
- Rust 混合架构记录：[RUST_MIGRATION.md](RUST_MIGRATION.md)
- 注意区分：`ResumableTransfer`、`HttpClients.transfer`、`TransferPolicy` 属于**下载引擎**
  （HTTP 断点续传 / 媒体头校验 / 下载 HTTP 客户端），与传输功能无关，仍然保留。

---

## 11. 版本记录

- **223 / e7fab83**：传输功能最后一次存在（空状态图标尺寸调整）。传输相关代码此时仍完整。
- **224**：按用户决定**彻底移除**传输功能（缺少设备测试与构建环境）：
  - 删除 `feature/.../feature/transfer/`（19 个文件）与 `feature/src/test/.../transfer/`（2 个测试）；
  - 删除 `core/.../core/transfer/`（6 个文件）与 `core/src/test/.../core/transfer/`（2 个测试）；
  - 删除 `core/src/main/rust/src/transfer_bridge.rs`、`shared-rust/transfer` 整个 crate（含 Cargo.toml/Cargo.lock/tests/CLI）；
  - `core/src/main/rust/Cargo.toml` 移除 `omni-transfer`、`tokio`、`serde_json`（仅传输桥使用）；
  - `OmniNative.kt` 移除全部 `nativeTransfer*` 声明与 `transfer*` 包装，ABI 版本 5 → 6（Rust `lib.rs` 同步）；
  - 数据库 `DB_VERSION` 4 → 5，`MIGRATION_4_5` DROP `transfer_history`，移除实体与 DAO；
  - `OmniSettings` / `SettingsRepository` / `SettingsViewModel` / `SettingsScreen` 移除 4 个传输开关与 `TransferSettingsScreen`；
  - `Route.kt` 移除 5 个传输路由与 `Destination.TRANSFER`（一级 Tab 由 4 个变 3 个：媒体 / 转换 / 设置）；
  - `MainActivity.kt` / `MainShell.kt` 移除对应回调、路由与 `TransferScreen`；
  - `app/src/main/AndroidManifest.xml` 移除 `ACCESS_LOCAL_NETWORK` / `CAMERA` / `QUERY_ALL_PACKAGES` 与 MAIN/LAUNCHER `<queries>`；`core` manifest 移除 `TransferForegroundService`；
  - `feature/build.gradle.kts` 与 `gradle/libs.versions.toml` 移除 zxing（core / embedded）依赖；
  - 删除已无人引用的 `core/.../ui/component/TopBarScrollSync.kt`（原为传输页/应用选择页的顶栏对齐工具）；
  - 原 `docs/transfer-implementation.md` 改写为本文档，仅保留技术设计与未来构想。
  - 仍保留的下载引擎 `ResumableTransfer` / `TransferPolicy` / `HttpClients.transfer` 是下载 HTTP 传输相关，不属于本功能，未动。

- **225**：3 个 Tab 的底栏宽度按 Tab 数同比缩短（底栏宽度 = 4 Tab 基准宽度 `屏宽 - 2×24dp` × `Tab 数 / 4`，即 3/4 宽）：
  - `MainShell.kt` 用 `BoxWithConstraints` 计算 `bottomBarWidthFraction = navItems.size / 4f`，
    HyperOS Glass 底栏的 `padding(horizontal = …)` 随之增大（如 412dp 屏：364dp → 273dp，两侧留白 24dp → 69.5dp），单项宽度不变；
  - `IosLiquidGlassNavigationBar` 新增 `contentWidthFraction: Float = 1f`，把原始胶囊宽度按比例缩放后反推两侧留白，iOS 液态玻璃底栏同样同比缩短。

