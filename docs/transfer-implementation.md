# 文件传输实施记录（阶段 1）

> 对应需求文档：`Omni_Android_Windows_File_Transfer_Technical_Design.md` v1.1
> 状态：**阶段 1–3 核心能力已实现**（阶段 3 部分子项、阶段 4–5 未完成，见第 2 节）。

## 1. 已落地范围

| 能力 | 状态 | 说明 |
|---|---|---|
| Android ↔ Windows 双向单文件传输 | ✅ 已实测 | Windows 端为 CLI 联调工具，桌面 UI 未做 |
| TLS 1.3 加密 | ✅ | rustls 0.23（ring provider） |
| 设备身份（自签证书 + SHA-256 指纹） | ✅ | rcgen ECDSA P-256 |
| 证书指纹钉扎（防中间人） | ✅ 已实测 | 指纹不符直接握手失败，实测被拒 |
| 分块流式传输（默认 1 MiB） | ✅ | 不整文件读入内存 |
| SHA-256 完整性校验 | ✅ 已实测 | 3 MiB 文件两端哈希一致 |
| 断点续传（偏移协商） | ✅ 有单测 | `Accept{offset}` + `.part` 追加；UI 未暴露 |
| 安全暂存（`.part` → 校验 → rename） | ✅ | 校验失败不产出成品 |
| 同名文件默认不覆盖 | ✅ | 目标存在即 `Reject`（除非显式 allow_overwrite） |
| 文件名安全校验 | ✅ | 拒绝 `/`、`\`、`..`、NUL |
| Android 端接收落盘 | ✅ 已实测 | 私有暂存 → 校验 → MediaStore `Download/Omni/OmniTransfer` |
| **双向 TLS 身份核验** | ✅ 有 e2e | 服务端强制要客户端证书；已配对模式只放行信任指纹 |
| **局域网发现（mDNS）** | ✅ 已实现 | Android 用 `NsdManager`，Windows 用 `mdns-sd`，同一服务类型 |
| **配对码（二维码载荷）** | ✅ 有单测 | `omni://pair?v=1&h=&p=&f=&n=`，设备名百分号编码 |
| **多文件一次会话** | ✅ 有 e2e | `accept_session` / `send_many`，单文件被拒不中断会话 |
| **实时进度** | ✅ 已实现 | Rust 原子量 + Kotlin 200ms 轮询；UI 进度条 + 阶段文案 |
| **取消传输** | ✅ 已实现 | `nativeTransferCancel`，分块边界生效 |

## 2. 尚未实现

### 阶段 3 未完成子项
1. **同名文件覆盖策略设置**：Rust 侧已支持 `allow_overwrite`，但还没接到设置页
2. **后台自动接收策略**：仅 Wi-Fi / 计量网络 / 仅充电、大小上限、可信设备白名单
3. **暂停 / 继续**：目前只有「取消」；暂停需要保留连接与偏移协商
4. **传输历史持久化**（Room）与失败重试
5. **文件夹传输**（目录递归清单）

### 阶段 4（群发与多节点）
- 局域网一对多群发、P2P 多节点分发、逐设备授权、任务隔离
- **完全未开始**

### 阶段 5（目录同步与产品化）
- 目录增量同步、双向同步、冲突检测/预览/恢复
- Windows 桌面 UI（WinUI 3）、Android 前台传输服务与通知
- **完全未开始**

### 二维码扫描（相机）
- 目前实现了**配对码的生成与解析**（文本粘贴/复制），
  二维码**图像生成与相机扫描未接入**（需要新增相机与条码依赖）

## 3. 代码结构

```
shared-rust/transfer/            # 跨平台共享 crate（Android + Windows 同一份）
  src/lib.rs                     # 错误类型、协议版本、默认分块
  src/protocol.rs                # JSON Lines 控制帧 + 校验
  src/identity.rs                # 自签证书身份 + 指纹
  src/tls.rs                     # rustls 配置 + 指纹钉扎验证器
  src/transfer.rs                # 分块发送/接收、SHA-256、续传
  src/server.rs                  # 监听 + 一次完整会话 + 文件名安全校验
  src/bin/omni_transfer_cli.rs   # 联调 CLI（Windows 侧验证用）

core/src/main/rust/src/transfer_bridge.rs   # JNI 入口
core/src/main/kotlin/.../core/transfer/     # 身份存储 + 仓库
feature/src/main/kotlin/.../feature/transfer/  # 「文件传输」页面 + ViewModel
```

## 4. 实测记录（2026-12-21）

### 4.1 Rust 单元测试

```
cargo test（shared-rust/transfer）
test result: ok. 16 passed; 0 failed
```

```
cargo test（shared-rust/transfer）
29 单测 + 7 端到端集成 = 36 项通过
```

单元测试覆盖：协议帧往返、Hello 版本校验、身份指纹一致性/唯一性、私钥不外泄
（Debug 不含 `PRIVATE KEY`）、TLS 配置构建、分块收发往返、校验失败不产出成品、
偏移续传、配对码编解码与各类非法输入、进度快照编解码、取消标志生命周期。

端到端集成（真实 TLS 握手）：
- 双向 TLS 传输成功，SHA-256 一致、无 `.part` 残留
- 不受信任的客户端证书 → 握手失败、零写入
- 服务端指纹错误 → 客户端拒绝连接
- 同名文件默认不覆盖，原文件原样保留
- **多文件会话**：3 个不同大小文件全部传输且逐字节一致

### 4.2 Windows → Windows（同机回环）

```
3 MiB 随机文件，TLS + 指纹钉扎
发送: sent=payload.bin
接收: received=...\dest\payload.bin size=3145728
      sha256=069750240da6465b4f23faf9635c973f6cc7d85718ab784fd0a1172d49e4080b
源文件 sha256 完全一致；无 .part 残留
```

### 4.3 指纹不匹配必须失败

```
发送端用全 0 指纹连接
→ 错误：TLS 握手失败：服务端证书指纹不匹配（期望 000000000000…，实际 27480094da24…）
接收端目录为空，未写入任何文件
```

### 4.4 Windows → Android（真实跨端）

```
设备：lepao_test（Android 37.2, x86_64）
连接：adb forward tcp:47811 → 设备 0.0.0.0:47811
发送: sent=payload.bin（3 MiB）
设备: /sdcard/Download/Omni/OmniTransfer/payload.bin  3145728 字节
sha256sum: 069750240da6465b4f23faf9635c973f6cc7d85718ab784fd0a1172d49e4080b
          与源文件一致
页面显示：最近接收：payload.bin / 3 MB · 校验通过 · 已保存到 Download/Omni/OmniTransfer
无 .part 残留
```

（设备指纹显示为 `e9326903325e28cf6a132ac5a2cbe113eeee193cb830b68e2eae29e47b64662f`，
由 Rust 在设备上生成，说明 rcgen/rustls 在 arm64 + Android NDK 下正常工作。）

## 5. 已知限制与风险

1. **ARM64 only**：APK 仅打包 `arm64-v8a`，x86_64 模拟器依赖系统翻译层（本项目既有约束）。
2. **`.so` 体积**：Rust 原生库从 ~1.0 MB 增至 **2.16 MB**（+rustls/tokio/rcgen）。
   相对 APK 体积约 +1.2%，已通过 `opt-level="z"` + LTO + strip 控制。
3. **一次一个会话**：`nativeTransferServe` 接收一个文件后即返回；持续监听需 UI 再次点击。
4. **进度为会话级**：没有分块进度回调到 Kotlin（阶段 3 补 JNI 回调表）。
5. **无 mDNS**：必须手动输入地址 + 指纹；这是最影响易用性的缺口。
6. **发送端身份未双向校验**：当前是「客户端校验服务端指纹」，服务端未强制校验客户端证书
   （文档要求的双向身份核验需在阶段 2 与配对流程一起做）。


## 6. 权限说明（Android 17+ 局域网权限）

### 现象与结论

Android 17（API 37）把局域网访问列为**运行时危险权限** `android.permission.ACCESS_LOCAL_NETWORK`：
未授予前，系统会用自己的「选择要连接的设备」弹窗拦截，mDNS 与 TCP 直连都拿不到。

这不是本项目的额外要求。对照 `D:\Android\Clone\Share\localsend`：

- `app/android/app/src/main/AndroidManifest.xml` 声明了同一个 `ACCESS_LOCAL_NETWORK`
  （注释：Android 17+ blocks local network traffic without this runtime permission）
- `MainActivity.kt` 在 `SDK_INT >= 37` 时用 `requestPermissions` 申请该权限
- `init.dart` 在启动 server 与 discovery 之前申请
- `CHANGELOG.md` 有 `fix(android): add missing ACCESS_LOCAL_NETWORK permission that is required for Android 17+`

localsend **没有**申请的是 `NEARBY_WIFI_DEVICES` 与定位权限；本项目同样没有申请。
因此二者权限集合一致，只是我们之前申请时机不够克制。

### 本次优化

1. **只在 Android 17+ 申请**：低版本该权限不存在，`checkSelfPermission` 恒为 DENIED，
   不判版本会弹出无法授予的请求；低版本局域网访问隐式放行（与 localsend 一致）
2. **进入页面不再自动触发发现**：原先 ViewModel init 里直接 `startDiscovery()`，
   一进「传输」页就弹系统权限框；现在只有用户点「搜索」/「开始接收」等明确动作时才申请，
   意图更清楚（`withLocalNetwork` 统一包裹）
3. **移除 `CHANGE_WIFI_MULTICAST_STATE`**：项目用 `NsdManager` 做发现，没有自建组播 socket，
   该权限用不到
4. 拒绝权限时的提示改为「需要「本地网络」权限才能收发文件」

合并后的清单只有：INTERNET / ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE /
ACCESS_LOCAL_NETWORK / CAMERA（仅扫码）/ 媒体读取 / POST_NOTIFICATIONS / 前台服务相关。


## 7. 传输页改版（顶部选择卡片 / 二维码二级页 / More 菜单）

### 页面结构

- **顶部选择卡片**（与转换格式页顶部卡片同款：Card + 标题 + 副标题 + 等宽图标按钮）：
  - 第一行：媒体（Image）/ 文件（File）/ 应用（Folder）
  - 第二行：剪贴板（ScreenCapture）/ 文本（Document）/ 文件夹（Folder）
  - 媒体 = 图片 + 视频合并，使用 `PickMultipleVisualMedia` + `ImageAndVideo`，可一次多选
  - 应用 = 列出可启动应用（manifest 声明 MAIN/LAUNCHER `<queries>`），选中后把其 base.apk 加入发送
  - 剪贴板 = 剪贴板文本落成 .txt 文件；文本 = 弹窗输入文本落成 .txt 文件
- **顶栏**：
  - 左：`QrCode` 图标 → 二维码配对二级页（本机配对码 / 二维码图 / 复制 / 扫码 / 粘贴配对码）
  - 右：`Scan` → 相机扫码；配对成功后若已选文件直接发送（`applyPairingCode(autoSend = true)`）
  - 右：`More` → `GlassTransformPopup`：「传输设置」→ 文件传输设置二级页；「关于」→ 提示说明二级页
- 移除传输页的「本机身份 / 设备指纹」卡片与底部说明卡片（说明移入「关于」页）
- 墨迹：`QrCode` 不在 miuix-icons-symbol 0.9.5-rc06 中，`TransferIcons.kt` 手绘同款
  ImageVector（避免引入整包 material-icons-extended）

### 核对设备指纹开关

- `OmniSettings.transferVerifyFingerprint` 默认 **开启**，在「文件传输设置 → 设备核验」中可关闭
- 开启：连接前必须核对对端证书指纹（二维码 / 局域网发现自动带入），不一致直接拒绝
- 关闭：ViewModel 传空指纹；Rust `PinnedFingerprintVerifier` 把空 expected 视为跳过钉扎
  （握手签名仍由 rustls 的 verify_tls12/13_signature 校验，保证会话加密）
- 修复：`SettingsRepository.settings` 之前漏读了 `transferAllowOverwrite` /
  `transferAutoReceive`，开关只写不读；本次一并补上映射并新增上述字段

### CI

- 版本号与功能改动同提交、单次推送：本地 `assembleRelease` 回写 versionCode 并产出 APK 到
  `D:\Android\Apk\Release`，随后一次 `git push` 触发一轮 CI（同 sha 产物版本一致）
- ci.yml：并发组改为按 ref 归并、`cancel-in-progress: true`，连续推送只保留最新一轮


## 8. 传输页第二轮改版

### 顶部选择卡片与已选预览

- 未选文件：一张卡片，六入口两行——媒体(Image)/文件(File)/应用(Dialer)，剪贴板(ScreenCapture)/文本(Document)/文件夹(Folder)
- 已选文件：同一位置换成预览卡片，自上而下是
  1. 标题「选择」
  2. 文件数
  3. 总大小
  4. 单独一行横向滚动的缩略图（媒体=缩略图，文档/文本=格式图标，应用=软件图标）
  5. 两个 Button：左「编辑」（点缩略图移除）、右「添加」
- 「添加」弹出 `GlassBottomSheet`（rc06 没有公开的 `GlassHalfBottomSheet`，用标准半屏 Glass BottomSheet 承载六入口）

### 顶栏

- 左侧 `QrCode` → 二维码配对二级页（图标用 miuix 官方 `MiuixIcons.Symbol.QrCode`；
  rc06 的 miuix-icons-symbol 还没收录它，从上游 main 分支取同款 VariableSymbol 源码放入
  `feature/src/main/kotlin/top/yukonga/miuix/kmp/icon/symbol/QrCode.kt`，不使用 Material 图标）
- 右侧依次 `Send`（传输历史二级页）/ `Scan`（相机扫码）/ `More`（传输设置、关于）
- 多个动作按钮显式包 `Row(horizontalArrangement = Arrangement.spacedBy(8.dp))`：
  `GlassTopAppBar` 的 actions 是无间距 Row，直接并列会贴在一起（官方示例同样这样写）

### 应用选择独立成二级页

- 每一项：左侧应用图标 + 右侧标题；下方一行 `<apk 大小> | <版本>`；最底部包名
- 选中后 base APK 复制到缓存，经 `TransferAppPickRelay` 交回传输页加入待发送列表
  （`PickedFile.kind = APP`，带包名用于显示软件图标）

### 附近设备

- 从传输设置里开关控制（`transferNearbyEnabled`，默认开启，Switch）
- 位置移到选择卡片正下方
- 打开即自动发现（仅在有局域网权限时静默启动；缺权限时卡片里给「开启」按钮，不主动弹系统框）
- 只列手机 / 平板 / 电脑：`classifyPeerDevice()` 按广播 `t` 字段与设备名判断
  - 手机 → `Phone`；折叠屏 → `FlipPhone`；iPhone → `Iphone`；平板 → `PadMyDevice`；电脑 → `Computer`
  - 认不出的（电视、打印机等）不显示
- mDNS TXT 增加 `t` 字段用于自称设备类型（仅展示用，不作信任依据）

### 设置页首帧闪烁（界面缩放 / 默认下载内容）

根因是 `SettingsViewModel.state` 的 `stateIn` 初值给了 `UiState()`（内含 `OmniSettings()` 默认值），
DataStore 异步读完才回真值，于是首帧先渲染默认值再动画到用户值。

修法：初值改成 `null`，各设置页 `val settings = state?.settings ?: return`
（还没读到真值就不画设置项）。已应用到设置首页 / 下载设置 / 传输设置 / 主题设置。
新增设置页必须沿用该约定，不要再给默认值兜底。


## 9. 传输页分段 Tab、顶部间距与稳定性修复

### 顶部分段 Tab：接收文件 / 发送文件

- 顶栏 `bottomContent` 放 `GlassSegmentedTabRow`（与下载页同一套 `TabPagerState` + `HorizontalPager`）
  - 第一个 Tab「接收文件」：本机地址 / 二维码配对入口 → 监听端口与开始/停止 → 最近接收
  - 第二个 Tab「发送文件」：顶部选择卡片 → 附近设备 → 对端地址/端口/指纹 → 发送 → 进度 → 目录同步
- 每页各一个 `LazyListState`，切 Tab 各自记住滚动位置
- 打开 More 菜单 / 文本弹窗 / 添加 BottomSheet 时禁用 pager 横滑，避免误滑走 Tab
- 关闭模糊时 `surfaceAlpha = 0`，避免玻璃层发灰

### 顶部卡片与顶栏的间距

- `contentPadding.top` 由 `innerPadding.calculateTopPadding()` 改为 `+ 12.dp`
  （Miuix 分组卡片外部间距规范：卡片与标题/顶栏之间 12.dp；HomeScreen 同写法）
- 转换格式页同样补 12.dp，并删掉源文件卡片头上的 `SmallTitle("源文件")`

### 闪退：Duplicate contentKey on the back stack

- 现象：快速连点入口（或手指抖动双击）→ `IllegalArgumentException: Duplicate contentKey on the back stack: TransferAppPicker`
- 原因：miuix-nav 的 `NavDisplay` 要求整条返回栈 contentKey 唯一；同一个 data object 路由连续 add 两次就抛异常
- 修法：`MainActivity` 加统一受保护入栈 `push(route)`：栈顶已是同一路由就忽略，否则才 add
  （不用延时防抖，避免「点了没反应」）；所有 `backStack.add(Route.X)` 改为 `push(Route.X)`

### 二维码配对页卡顿

- 原因：二级页各自 `hiltViewModel()` 拿到的是**另一个** `TransferViewModel` 实例，进页面会重建并重跑 init：
  读设置、再起一路 mDNS 发现、生成配对码、枚举网卡取本机 IP、建同步目录；
  另外 ZXing 二维码编码（720px 位图）原本在组合期主线程执行
- 修法：
  - 新增 `sharedTransferViewModel()`：取 Activity 作用域的同一个 ViewModel（传输主页/二维码/历史共用）
  - `TransferViewModel.init` 里身份生成 / 本机 IP / 配对码 / 同步目录 全部包进 `withContext(Dispatchers.IO)`
  - 二维码位图改用 `produceState` + `Dispatchers.Default` 后台生成，不阻塞首帧


## 10. 应用选择页性能、排序过滤与分段 Tab 的模糊修复

### 应用选择页「加载半天」

旧实现三处问题叠加，进页面直接卡住：

1. `remember { loadAppsWithIcon(context) }` 在**组合期主线程**同步跑完整扫描：
   每个应用 `loadIcon`（解 drawable）+ `getPackageInfo`（IPC）+ `File.length()`，
   几百个应用就是几百次 IPC 与位图分配；
2. 图标在扫描阶段**全部**解码成 96px 位图常驻内存；
3. 列表用 `SettingsGroup` + `forEach` 一次性组合所有行，没有虚拟化。

现在：

- 扫描走 `produceState` + `Dispatchers.IO`，`initialValue = null` 表示「未加载完」
  （空列表无法区分加载中与真的没有应用，否则首帧会先闪「正在读取」再跳列表）；
- 只取元数据，**图标按行懒加载**（每行自己的 `produceState` + IO），滚出组合即释放；
- 列表改为 keyed `LazyColumn` items，只组合可见行；
- 复制 APK 也放到 IO 线程。

### 应用页顶栏：Sort1 排序 + More 过滤

`GlassGroupedDropdown` 在 miuix rc06 与 main 分支**都不存在**（已核对源码与 docs），
改用功能等价的 `GlassIconDropdownMenu` + `DropdownEntry`：
它天然支持分组，**每组之间自动画分隔线**，正好满足「前四项排序、分隔线后是倒序」。

- `Sort1` 菜单：应用名 / 包名 / 安装时间 / 更新时间 → 分隔线 → 倒序（默认**不**倒序）
- `More` 菜单：显示系统应用 / 显示系统框架应用 / 显示 Overlay 应用

数据来源从 `queryIntentActivities(MAIN/LAUNCHER)` 换成 `getInstalledApplications`：
后者才看得到系统框架与 Overlay 包。再额外查一次 launcher 集合区分三类：

| 类别 | 判定 |
|---|---|
| Overlay | `FLAG_OVERLAY`（`1 shl 7`，API 29+ 才有常量，用字面量保证低版本可编译） |
| 框架 | `FLAG_SYSTEM` 且无 launcher 入口 |
| 系统应用 | `FLAG_SYSTEM` 且有 launcher 入口 |
| 用户应用 | 其余，**始终显示** |

### 切 Tab 后渐进式模糊不消失

- 现象：发送页上滑 → 切到接收页 → 再切回发送页，顶栏的渐进式模糊带一直糊着
- 原因：两个 Tab **共用一个** `MiuixScrollBehavior`。它的 `state.collapsedFraction`
  是被「哪一页正在滚」驱动的有状态对象；发送页滚上去后该值停在 1，
  切到没滚过的接收页时没有任何东西把它重置回 0，
  于是 `GlassTopAppBar` 的 `bandProgress` 恒为 1
- 修法：每页各一份 `MiuixScrollBehavior` + `LazyListState`（Tab 固定 2 个，显式声明；
  `MiuixScrollBehavior()` 本身是 `@Composable`，不能放进 `remember` 的 lambda）；
  顶栏跟随 `tabState.selectedPage`（点击即刻生效的目标页）而不是 pager 的
  `currentPage`（切页动画期间会在两页间翻转，会让模糊带抖动）


## 11. 应用页：恢复应用列表、搜索、菜单层级与连续大卡

### 应用列表只剩 1 个（图 1 的「应用 (1)」）

上一版把扫描从 `queryIntentActivities(MAIN/LAUNCHER)` 换成 `getInstalledApplications`，
但 manifest 的 `<queries>` 只声明了 MAIN/LAUNCHER 可见性。Android 11+ 的**包可见性**会让
`getInstalledApplications()` 只返回自身和 queries 里点名的包，于是只剩 Omni 自己。

修法：manifest 增加 `QUERY_ALL_PACKAGES`（顶层 `<uses-permission>`，不是 `<queries>` 里）。
这是收发/备份 APK 类工具的正当用途；同时保留 MAIN/LAUNCHER 的 queries 供图库选择器使用。

### 应用列表样式（图 6）

连续大卡：首行圆上角、末行圆下角、中间直角，行间无间距无分隔线 —— 与下载页 `TaskCard` 同一套
`clip(RoundedCornerShape(...))` 做法（`Card(cornerRadius = 0.dp)` 由 `clip` 提供圆角）。
每行：左图标（44dp，按需解码）+ 右列三行文本：

1. 应用名
2. `软件大小 | 软件版本`
3. 软件包名

行直接注册在 `SettingsPage` 的 `LazyListScope` 上（`items(count, key)`），
不能再包一层 `LazyColumn`（会在外层 LazyColumn 的 item 里测量到无限高度而崩溃）。

### 删除图 5 的汇总卡

原来那张「排序：应用名 / 可启动应用 N 个」的 `SettingsGroup` 汇总卡已删除，
信息只剩排序/过滤/搜索三项状态本身，不再占一张卡。

### 顶栏按钮与层级（图 1/2/3/4）

- 三个按钮（搜索 / 排序 / 更多）用 `Row(horizontalArrangement = Arrangement.spacedBy(8.dp))`
  包一层留间距（与传输页同写法；之前直接并列贴在一起）
- 下拉菜单提交到 `TopLayer`（与设置页 `DropdownPopup` 相同）：
  之前菜单渲染在 `Scaffold` 的 content 盒里，被顶栏裁切、且顶栏按钮压到菜单上面
- 两个菜单**互斥**：打开排序前先关「更多」，反之亦然
- 排序菜单：四项排序字段 → 分隔线 → 倒序（默认不倒序）；`DropdownEntry` 每组自动画分隔线

### 搜索（GlassSearchOverlay）

- `Sort1` 左边加 `Search` 按钮，`GlassSearchOverlay` 全屏浮层，输入即过滤
- 匹配方式：应用名子串 / 包名子串 / **拼音首字母**（`wx` → 微信、`txsp` → 腾讯视频、`blbl` → 哔哩哔哩）
- 拼音实现见 `PinyinIndex.kt`：GB2312 6763 字的首字母**查表**（按 GB 码位索引），
  由 `pypinyin` 生成；不用区间法（GB2312 并非严格按拼音排序，乐/哔 等会误判）。
  首字母在扫描时算好缓存在 `AppListEntry.pinyinInitials`，搜索时纯字符串比较
- rc06 的 `GlassSearchOverlay` **没有** `queryState` 参数（参考仓库是更新版本），
  查询文本从 content lambda 的 `query` 参数拿到


## 12. 统一页面顶部间距、应用页长按多选、找回应用列表（198）

### 12.1 顶部间距收敛为共享元素 `pageTopPadding`

问题反复出现：媒体页（`HomeScreen`）和转换页（`ConvertScreen`）早期调过
`top = innerPadding.calculateTopPadding() + 12.dp`，其他页面要么没加、要么各写各的。
`SettingsPage` 这一路（应用选择 / 主题设置 / 传输记录 / 二维码 / 转换设置…）全都没有加，
**应用选择页顶着标题的根因就是这个**。

现在在 `core/ui/component/PageContentPadding.kt` 定义唯一来源：

```kotlin
val PageTopCardGap: Dp = 12.dp
fun pageTopPadding(innerPadding: PaddingValues): Dp =
    innerPadding.calculateTopPadding() + PageTopCardGap
```

所有 `Scaffold` 内容页的 `contentPadding.top` 必须写 `top = pageTopPadding(innerPadding)`，
**不要再手写 `calculateTopPadding()`**。本轮已统一：

| 页面 | 之前 | 现在 |
|---|---|---|
| `HomeScreen`（媒体） | `+ 12.dp` | `pageTopPadding(innerPadding)` |
| `ConvertScreen`（转换） | `+ 12.dp` | `pageTopPadding(innerPadding)` |
| `TransferScreen`（传输） | `+ 12.dp` | `pageTopPadding(innerPadding)` |
| `ConvertRecordsScreen`（转换记录） | 未加 | `pageTopPadding(innerPadding)` |
| `DownloadScreen`（下载） | 未加 | `pageTopPadding(innerPadding)` |
| `SettingsScaffold` → `SettingsPage`（应用选择 / 设置 / 传输记录 / 二维码 / 转换设置等全部） | 未加 | `pageTopPadding(innerPadding)` |

例外：`AboutScreen` 是 logo 主视觉页，logo 自带 `LogoTopGap = 52.dp` 的独立间距，
不是「顶栏 + 卡片」结构，保留原有布局。

`SettingsPage` 同时补了两个可选参数，供需要多选/动画标题的页面使用：
`titleAlpha: (() -> Float)?`、`navigationIcon: (@Composable () -> Unit)?`。

### 12.2 应用选择页长按多选（与下载页 / 转换记录页同一套）

- 默认**单击 = 单选**：点一行 → 复制 APK → 交给传输页 → 返回（不变）。
- **长按 = 进入多选**：`selection.selectionMode = true` 并勾选长按那一行。
- 复用 `SelectionUiState` + `rememberSelectionTopBarTitle` + `GlassTopBarNavIcon`
  （普通态返回箭头 / 多选态取消）+ `GlassTopBarSelectAllAction`（全选）
  + `GlassSelectionToolbar` + `GlassFloatingToolbar` + `GlassToolbarAction("发送", Send)`
  + `BackInterceptorHost`（返回键先退出多选）+ `ModalOverlayHost`。
- 多选态点击行切换勾选，行尾显示 `MiuixCheckbox`（显示用，`onClick = null`，点击交给 Card）。
- 底部工具栏「发送」：把选中的应用逐个复制 APK 到缓存然后一起交付。
- 中继改为列表：`TransferAppPickRelay.PickedApp?` → `List<PickedApp>?`，
  新增 `submitAll`；`TransferViewModel` 收集后逐条 `onFilePicked`（StateFlow 会合并快速发射，
  逐条 submit 会丢中间项）。单选仍走 `submit`（内部包成单元素列表），同一通道。

### 12.3 为什么 195 能拿到应用，196/197 拿不到

- **195**：用 `queryIntentActivities(MAIN/LAUNCHER)`。manifest 的 `<queries>` 已声明这个 intent，
  Android 11+ 包可见性下**无需任何权限**就能拿到全部有启动入口的应用。
- **196**：改成 `getInstalledApplications()` 想连系统/框架/Overlay 一起列。
  但该 API 受包可见性限制，`<queries>` 的 intent 声明**不能**让它返回其他包 →
  只剩 Omni 自己（截图里的「应用 (1)」）。
- **197**：加了 `<uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />`。
- **198（本轮）**：
  1. **两个来源取并集**：`getInstalledApplications` ∪ `queryIntentActivities(MAIN/LAUNCHER)`。
     即使某个 ROM 忽略 `QUERY_ALL_PACKAGES`，可启动应用也绝不会消失（回到 195 的行为），
     系统应用 / 框架 / Overlay 由前者补齐。
  2. 修 `isOverlay` 判断：之前用的 `1 shl 7` 实际是 `FLAG_UPDATED_SYSTEM_APP`（128），
     会误伤更新的系统应用；改用 `ApplicationInfo.isResourceOverlay()`。
  3. 单个应用解析失败不再拖垮整张列表（`mapNotNull` 内每项单独 `runCatching`）。


## 13. 多选 / 顶栏 / 卡片动画收成共享元素 + 应用列表性能 + 切 Tab 顶栏一致性（199）

### 13.1 共享元素清单（`core/ui/component`）

| 元素 | 文件 | 作用 |
|---|---|---|
| `TopBarIconButton` | `TopBarElements.kt` | 顶栏图标按钮，**左上角与右上角同一元素**（尺寸 / 材质 / 锚点修饰符一致） |
| `TopBarActionRow` | `TopBarElements.kt` | 顶栏动作按钮组，统一 8.dp 间距（修「两个按钮挨太近」） |
| `rememberSelectionTopBar` → `SelectionTopBar` | `SelectionComponents.kt` | 多选顶栏：标题（普通 ↔ 已选择 N 项）、返回/取消两态图标、全选动作 |
| `SelectionFloatingToolbar` | `SelectionComponents.kt` | 底部浮动工具栏容器（GlassSelectionToolbar + GlassFloatingToolbar + GlassToolbarRow） |
| `SelectionSystemHost` | `SelectionComponents.kt` | 返回键逐级处理（弹窗 → 多选 → 上一级）+ 模态遮罩登记 |
| `SelectionCheckboxTransition` | `SelectionComponents.kt` | 行尾「普通内容 ↔ 勾选框」出现/消失动画（始终组合，避免 AnimatedVisibility 首帧不播） |
| `LazyItemScope.animatedListItem()` | `SelectionComponents.kt` | 列表卡片出现/消失/位移过渡（`animateItem()`） |
| `pageTopPadding` | `PageContentPadding.kt` | 顶栏与首张卡片之间统一的 12.dp（第 12 节） |

迁移范围：下载页、转换记录页、应用选择页（多选三件套 + 勾选框动画 + 卡片动画）；
传输页 / 媒体页 / 转换页 / 关于页 / 设置页骨架（顶栏图标按钮与动作组）。

### 13.2 应用列表性能

| 问题 | 处理 |
|---|---|
| 每次进页面都重扫（等一会儿） | `AppListCache`：首次 IO 扫描后常驻；`TransferViewModel.init` 后台预热 |
| 逐包 `getPackageInfo`（N 次 IPC） | 改用一次 `getInstalledPackages(0)`，只有 launcher 兜底来源才补单包查询 |
| 同一应用图标反复解码 | `AppIconCache`（LruCache 160），`produceState` 首帧直接用缓存 |
| 搜索时逐项 lowercase / 拼串 | `AppListEntry.searchIndex`（扫描时预拼小写索引），搜索一次 `contains` |
| 打开搜索先铺全量列表 | 空查询不再返回全量；关闭（`expanded = false`）时不再组合结果列表，让收起动画不再被拖住 |

### 13.3 排序 / 筛选：先回顶部再应用

排序与筛选拆成「菜单选中值」和「列表实际使用的 applied 值」：
选择变化 → `animateScrollToItem(0)` 动画回顶 → 再切换 applied 值，配合
`animatedListItem()` 做换位/增删过渡（不再在列表中间错位、也不再把大标题压在内容上）。

### 13.4 传输页切 Tab 顶栏一致

两个原因：
1. Miuix `TopAppBarLayout` 只在 `onSizeChanged` 时把 `heightOffsetLimit` 写进**当前**
   scrollBehavior；切 Tab 换了 behavior 但尺寸没变 → 新 behavior 的折叠上限还是
   `-Float.MAX_VALUE` → 该页顶栏永远展开（图 3）。修法：`key(topBarPage)` 包住顶栏，
   切页时重建并重新测量。
2. 新 behavior 的 `heightOffset` 与列表实际滚动位置无关 → 追加以
   `snapshotFlow { heightOffsetLimit }` 等待测量完成后，按 `canScrollBackward`
   回填 `heightOffset` / `contentOffset`，保证任何 Tab 的顶栏都与其滚动状态一致。


## 14. 传输页切 Tab：共享滚动状态，恢复切换动画（200）

上一轮（199）为了修「切 Tab 顶栏状态不一致」用了 `key(topBarPage)` 重建顶栏，
副作用是 `GlassSegmentedTabRow` 也被重建 → **点 Tab 的指示器切换动画没了**。

按用户要求改回「两个 Tab 共用一个滚动状态」：

- 只保留一个 `MiuixScrollBehavior()`，两个 `LazyColumn` 都挂同一个
  `overScrollVertical` / `nestedScroll(scrollBehavior.nestedScrollConnection)`；
  任意一页滚动都会收起顶栏，切到另一页时保持同一状态（保持小标题）。
- 列表自身滚动位置仍各自独立（`receiveListState` / `sendListState`）。
- 去掉 `key(topBarPage)` 与切 Tab 的 `heightOffset` 回填逻辑 → 切 Tab 的 Tab 指示器动画恢复。
- `isContentScrolled` 也改为从共享 `scrollBehavior.state`（contentOffset / overscrollOffset）
  派生（`derivedStateOf`，不在组合期逐帧读），顶栏的按钮浮起 / 模糊带与标题状态保持一致。


## 15. 排序/过滤后强制回顶：清掉 LazyColumn 的 key 锚点（201）

现象：点排序后列表并没有回到顶部（顶部大标题压在内容上、没有渐进式模糊）。

根因：`LazyColumn` 用 **key 锚定首个可见项**。排序 / 过滤后顺序变了，它会把「旧的首个可见项」
在新顺序里的位置仍拉到顶部 —— 于是列表看似停在中间（`firstVisibleItemIndex` 不再是 0），
顶栏 `scrollBehavior` 的 `heightOffset` 又是 0（之前 at top）→ 大标题展开 + 内容滚动在下面。

修法：`LaunchedEffect(filterSignature)` 里先按原逻辑 `animateScrollToItem(0)`，应用新的
`applied*` 值之后，再调用一次 `listState.scrollToItem(0)` —— 它会把旧的 key 锚点
（`requestPositionAndForgetLastKnownKey`）清掉并把列表钉回第 0 项。
这样排序与「显示系统应用 / 框架 / Overlay」这些过滤切换的行为一致：都回顶部。


## 16. 转换格式：同类型多选，一起转换（202）

- 「图片 / 视频」按钮改用 `VendorGalleryMultiPickContract("image/*" / "video/*")`
  （新增 mimeType 参数，null 仍为媒体页的图片+视频混合多选）；
  「文件」按钮改用 `ActivityResultContracts.OpenMultipleDocuments()`。
- `ConvertViewModel`：
  - `UiState.sources: List<SourceFile>`（`source` 保留为 `sources.firstOrNull()` 的兼容 getter）；
  - `onSourcesPicked(context, uris)`：逐个读元信息 → **只保留与第一个文件同 FormatKind 的文件**
    （不同类型被忽略的数量写进 `UiState.notice`，UI 用 Toast 展示后 `clearNotice()`）；
  - `commonTargets(sources)`：对所有源文件可用目标取**交集**（选出来的目标对每个文件都有效，
    例如 jpg+png 时不会再出现 jpg→jpg / png→png 这类自我转换）；
  - `startConvert()`：每个源文件各 `enqueue` 一个任务（taskKey 带时间戳 + 序号 + 文件名），
    共用同一个 `selectedTarget`。
- `ConvertScreen`：`SourceCard` 接收 `sources`；单选沿用原缩略图行，多选显示「已选择 N 个文件 /
  类型 · 共 XX MB」+ 逐文件行（缩略图 + 名称 + 类型/大小标签）；开始按钮 Toast 带上数量。


## 17. 传输页「媒体」选视频、排序后顶栏不响应、返回手势冷启动偶发失效（203）

### 17.1 传输页媒体不能选视频

`VendorGalleryMultiPickContract()` 的混合 MIME（type 通配 + EXTRA_MIME_TYPES [image, video]）
在部分 ROM 的厂商图库（MIUI `PickGalleryActivity`）里只展示图片。改为「媒体」按钮先弹
`TransferMediaTypeSheet`（图片 / 视频），再用 `VendorGalleryMultiPickContract("image/*")`
或 `("video/*")` 的单类型多选 —— 图片和视频都能多选，且保留厂商图库相册分类。
`TransferAddSheet` 里的「媒体」入口同样走这个选择。

### 17.2 排序回顶后顶栏不响应滚动

`scrollToItem(0)` 是程序化滚动，不经过 nestedScroll → Miuix `ScrollBehavior.state` 的
`heightOffset / contentOffset` 还是排序前的旧值，顶栏折叠进度与列表实际位置脱节，
看起来就是「回到顶部了但标题/渐进式模糊不动」。
修法：`SettingsPage` 增加可选 `scrollBehavior` 参数（应用选择页自己持有并传入），
排序/过滤生效并 `scrollToItem(0)` 之后，等一帧再把 `heightOffset / contentOffset /
overscrollOffset` 显式归零（完全展开、无过滚），后续拖动由 nestedScroll 正常接管。

### 17.3 冷启动后偶发系统返回手势失效

`BackHandler`（OnBackPressedDispatcher）与 miuix-nav 的 `PredictiveBackHandlerWithSessions`
（NavigationEventDispatcher）在 activity-compose 1.13 上都挂到系统返回事件上，
「最后注册的生效」。之前预测性返回开着时仍无条件注册 BackHandler → 两个 handler 竞争，
注册顺序随重组变化 → 偶尔落到没启用的那条链上，就是「偶尔完全没反应，冷启动可恢复」。
修法：按窗口创建时实际读到的派发模式（`windowPredictiveBack`）二选一 ——
预测性返回开启时**不注册** BackHandler，交给 NavDisplay 的 handler 独占；
只有旧式派发（用户关闭预测性返回）时才注册 BackHandler。


## 18. 转换格式：可合并的目标多出「合并为一个文件」卡片（204）

- 可合并判定：`ConvertManager.canMerge(target)` ← `DocConverter.supportsMerge(target)`
  （目前仅 `TargetFormat.IMAGE_TO_PDF`）。
- `ConvertRequest` 新增 `extraSourceUris: List<String> = emptyList()`（排在 sourceUri 之后的其余源）。
- `DocConverter.imageToPdf`：`uris = [sourceUri] + extraSourceUris` 逐张解码、各写一页进同一个
  `PdfDocument`（多页 PDF）；进度按页汇报；失败时关闭文档并回收位图。
- `ConvertViewModel`：
  - `UiState.supportsMerge`（多张同类型图片 + 当前目标可合并）与 `mergeEnabled`；
  - `selectTarget` 重新计算 `supportsMerge`，目标不再支持合并时清掉勾选；
  - `setMergeEnabled(enabled)`；
  - `startConvert`：合并时只入队 1 个任务（`sourceUri` = 第一张，`extraSourceUris` = 其余），
    否则按原逻辑每张各一个任务。
- `ConvertScreen`：目标格式卡片下面新增 `item(key = "merge")`，
  `AnimatedVisibility(expandVertically + fadeIn / shrinkVertically + fadeOut)` 包裹一张 Card，
  内含 `CheckboxPreference("合并为一个文件", summary = "将 N 张图片合并成一个 PDF 文档")`。
  始终放在 LazyList 里（不可见时高度 0），这样展开/收起才有过渡动画。


## 19. 排序切换恢复 item 位移动画（204 内修）

203 为了修「排序回顶后顶栏不响应」在应用选择页的排序 effect 里加了 `withFrameNanos { }`，
把 `scrollToItem(0)` 推迟到新顺序完成布局之后：此时 `Modifier.animateItem()` 的位移
动画已经开始，紧接着的 `scrollToItem(0)` 又把滚动位置一次性钉死，动画被吞掉 ——
表现就是「切换排序没有动画」。

修法：去掉那次 `withFrameNanos`，恢复 202 的时序
（应用排序 → `scrollToItem(0)` 清 key 锚点 → 顶栏 scrollBehavior 状态归零），
位移动画与「回顶部 + 顶栏状态正确」三者可以共存。


## 20. 返回手势：删掉全部旧补丁，修真正的根因（204）

### 删除了什么

- 删除 `MainActivity` 里无条件/条件注册的 `BackHandler` 以及 200ms 去重窗口
  （`lastBackAt`）——这些都是在和 NavDisplay 自己的返回处理器抢事件。
- 删除 203 的 `predictiveBackDispatch = windowPredictiveBack ?: true` 条件注册逻辑。
- 删除「启动读到的 `lastAppliedValue` vs DataStore 真值」的窗口重建对账分支
  （它本身也是异步竞态的一部分）。
- 只保留 `onBack = { if (!backInterceptor.consume() && backStack.size > 1) backStack.removeLastOrNull() }`，
  返回完全交给 NavDisplay 内部的 `PredictiveBackHandlerWithSessions`
  （activity 1.13 的 OnBackPressedDispatcher 已经建在同一个 NavigationEventDispatcher 上，
  旧式/预测式两条派发都汇入它，不需要我们另注册 handler）。

### 真正的根因：启动期 ApplicationInfo 标志位的写入竞态

- `OmniApp.onCreate` 原来先写默认值 true，再在**后台协程**里按 DataStore 真值回写
  （若用户把预测性返回关了，就会回写成 false）。
- 而 `MainActivity` 在 `onCreate` 里读 `PredictiveBackSwitch.lastAppliedValue` 记为
  `windowPredictiveBack`，窗口创建（onResume 之后）时才真正读 ApplicationInfo 的标志位。
  回写时机可能落在两者之间 → 窗口按一个值派发，App 以为的是另一个值 →
  偶尔冷启动后返回手势失效。且 `OmniApp` 的异步回写也可能晚于窗口创建。
- 修法：增加**同步可读的 SharedPreferences 镜像**（`omni_predictive_back`）。
  `OmniApp.onCreate` 同步读出并写入 ApplicationInfo（在 Activity/窗口创建之前，值确定）；
  用户切换设置时（`LaunchedEffect(predictiveBack)`）才 apply + 写镜像 + recreate。
  `launchedEffect` 用 `rememberSaveable` 的 `appliedPredictiveBack` 防止重建后重复触发/失败死循环。


## 21. 应用选择页：排序 / 过滤切换都不再回顶部（205）

按需求取消「排序后回顶部」的旧行为：
- 删除 `appliedSort/appliedDescending/appliedShow*` 这层间接状态与两个 `LaunchedEffect`；
  排序与过滤开关直接作用于 `filterAndSortApps(...)` 的 `remember` 键。
- 不再调用 `animateScrollToItem(0)` / `scrollToItem(0)`，也不再把 `SettingsPage` 的
  `scrollBehavior` 传出来手动归零（没有程序化滚动，nestedScroll 正常驱动顶栏状态）。
- 列表切换排序 / 过滤时，LazyColumn 的 key 锚定会保留当前阅读位置（旧首个可见项仍为首个可见项），
  不会跳回顶部；`animatedListItem()` 的位移过渡照旧。


## 22. 顶栏大标题压在滚动内容上：新增 `rememberTopBarScrollSync`（206）

### 现象
应用选择页排序/过滤后、传输页从二级页返回或选中文件后，顶栏还是展开的大标题（没有渐进式模糊），
而列表内容已经滚到下面 —— 大标题叠在内容上。

### 根因
Miuix 顶栏的 `ScrollBehavior.state.heightOffset` **只由 nestedScroll 驱动**（用户手指滚动时）。
但列表位置还会因为非滚动原因变化：
- 排序/过滤重排后 `LazyColumn` 按 key 锚定，首个可见项被拉到新顺序里的位置（不走 nestedScroll）；
- 从二级页返回 / 选中文件后列表头部插入新卡片，`rememberLazyListState` 恢复/锚定滚动位置，
  而 `MiuixScrollBehavior()` 是 `remember` 的（不是 saveable）→ 重建后是展开态 `0`。

### 修法
新增 `core/.../ui/component/TopBarScrollSync.kt` 的 `rememberTopBarScrollSync(scrollBehavior, listState, trigger)`：
布局完成后（等 `heightOffsetLimit` 可用 + 两帧）把顶栏对齐到列表的 `canScrollBackward` ——
能往上滚 → `heightOffset = heightOffsetLimit`（收起）；否则 0（展开）；`contentOffset` 同步；`overscrollOffset = 0`。
只在失配时纠正（`abs(heightOffset - target) > 1f`），不干扰用户滚动中的渐进折叠动画。

- `TransferAppPickerScreen`：重新持有 `scrollBehavior` 传给 `SettingsPage`，
  `trigger = listOf(sort, descending, showSystemApps, showFrameworkApps, showOverlayApps)` —— 排序/过滤重排后对齐。
- `TransferScreen`：`LaunchedEffect(pickedCount)`（`state.pickedFiles.size`）—— 首次进入（从二级页返回）
  与选中文件后内容变化时对齐当前 Tab 的 `receiveListState/sendListState`；切 Tab 不触发（两页共用一份滚动状态是预期行为）。


## 23. 应用选择页排序：保持「当前滚动值」，不跟随应用（207）

需求：更换排序时只在**当前滚动值**进行（同一个 `firstVisibleItemIndex` +
`firstVisibleItemScrollOffset`），既不回顶，也不按 key 锚定跟着旧首项跑。

- 重新引入 `appliedSort / appliedDescending / appliedShow*` 间接状态，由
  `LaunchedEffect(filterSignature)` 驱动；effect 里先记下当前 `index/offset`，
  写入 applied 值后调用 `listState.scrollToItem(index, offset)`：
  - 清掉 LazyColumn 的 key 锚点（否则旧首个可见项会被拉到它在新顺序里的位置 = 跟随应用）；
  - 把列表钉回原来的数值位置（不回顶部）。
- `rememberTopBarScrollSync` 的 trigger 改用 applied 值；位置数值不变 → 顶栏状态仍一致（通常无需纠正）。


## 24. 传输页切页后的顶栏错位（发送页 / 接收页共用顶栏折叠状态）

发送页与接收页各自保存列表滚动位置，但共用一份 `scrollBehavior`。之前的顶栏对齐只在
`pickedCount` 变化时执行；切页不触发 → 接收页回顶后切回仍处于滚动位置的发送页时，
顶栏还是上一页的展开态，出现标题、分段栏与内容重叠。

- 删除 `TransferScreen` 里手写的 `LaunchedEffect(pickedCount)` 同步块；
- 改为在屏幕级调用**一处** `rememberTopBarScrollSync(scrollBehavior, listState = activeListState, trigger = pickedCount)`，
  `activeListState = if (topBarPage == 0) receiveListState else sendListState` ——
  `listState` 变化（切页）或 `pickedCount` 变化时都会重新对齐：当前列表 `canScrollBackward` → 收起，否则展开；
- 两个列表各自保留位置；顶栏仍是同一个 `scrollBehavior`；Pager/Tab 动画不动；不回顶、不重建顶栏；
  不记录每页的半折叠进度（按最小修复约定）。
- 同步清理不再使用的 import（`withFrameNanos`、`kotlin.math.abs`、`kotlinx.coroutines.flow.first`）。


## 25. 顶栏对齐改为弹簧过渡，切页不再「瞬移」

24 的 `rememberTopBarScrollSync` 在失配时直接给 `heightOffset / contentOffset` 赋值 ——
切页（或过滤）时顶栏的标题、渐进模糊、按钮浮起会一帧跳到位，观感是「瞬移」。

- 改为 `Animatable` + Miuix 顶栏自己的弹簧：收起用 `GlassMotion.barCollapse<Float>()`，
  展开用 `GlassMotion.barExpand<Float>()`；`heightOffset` 与 `contentOffset` 同步动画
  （后者决定 `isContentScrolled` 浮起判定与 `overlappedFraction`）。
- 监听 `listState.isScrollInProgress`：用户一旦开始拖动列表，立刻取消同步动画，
  把 `heightOffset` 的控制权还给 nestedScroll，不与用户滚动抢状态。
- 目标与当前差 <= 1f 时直接跳过（保持原有「只做失配纠正」的语义）。
- 动画中途再次切页 / 触发键变化：LaunchedEffect 重启，从当前中间值继续动画到新目标。


## 26. 移除接收页「监听端口」，修复下载页「已完成」Tab 的 More 菜单（212）

### 26.1 传输页「接收」卡片不再暴露监听端口

「监听端口」输入框看起来能自定义接收端口，实际改不动真正的链路：

- 配对码 / 二维码固定用 `DEFAULT_PORT`（47811）生成 —— `repository.pairingCode(local, DEFAULT_PORT, DEVICE_NAME)`；
- 对端默认端口也是 `DEFAULT_PORT`，发现广播同样按该端口注册；
- 只有 `startReceive()` 读 `state.port`。

于是用户改成别的端口后，二维码里的地址仍是 `IP:47811`，对端扫码后连不上；
这个输入框不提供能力，只提供「配置与真实监听端口不一致」的坑。

- 删除接收卡片里的 `PortRow(title = "监听端口")`；
- `UiState.port` 与 `setPort()` 一并删除（无其它引用）；
- `startReceive()` 直接用常量 `DEFAULT_PORT`（去掉端口合法性校验分支）；
- 「本机地址」与二维码页的提示文案都改成 `${'$'}{localAddress}:${'$'}{TransferViewModel.DEFAULT_PORT}`；
- `PortRow` 私有 composable 保留 —— 发送页的「对端地址 / 对端端口 / 对端指纹」仍在用。

### 26.2 下载页「已完成」Tab 的 More 菜单只剩「下载设置」

旧逻辑按 `state.filter == Filter.DONE` 在「已完成」页普通态**隐藏** More（历史注释：
「已完成页没有可开始/暂停的任务，菜单点开全是空操作」）。这条判断本身不成立：
`tasksFor(DONE)` 是 `filter { !it.isActive }`，里面混着 PAUSED / FAILED / CANCELLED，
「全部开始」对它有意义；「下载设置」更是所有筛选页都该能进。

更关键的是它会和浮层锚点打架：

- `state.filter` 走 ViewModel 的 `combine` + `stateIn`，比 `filterTabState.selectedPage`
  慢一帧；切到「已完成」时按钮仍在，用户点开菜单的那一帧 `normalVisible` 才翻成 `false`；
- `TopBarStateContent` 的 `AnimatedContent` 把整个 More 子树移出组合 →
  `glassPopupAnchor` 的节点 detach，锚点 `containerBounds` 退化成 `Rect.Zero` →
  已打开的 `GlassTransformPopup` 测量/定位崩掉，只剩最后一个 item 能正常摆放
  （用户看到的就是「只显示下载设置」）。

- `DownloadScreen` 去掉 `hideInDoneTab`，改为 `topBar.Actions { ... }`（`normalVisible` 用默认 `true`）；
- 三个菜单项（全部开始 / 全部暂停 / 下载设置）在所有筛选页始终渲染；
- `SelectionComponents` 里 `normalVisible` 的注释同步更新（示例改成转换记录页 ——
  它才是真正「普通态不放按钮」的调用方）。


## 27. 传输页精简（二维码配对行 / 接收入口 / 目录同步）、PhoneIcon、顶栏折叠保持与已完成页菜单（213）

### 27.1 下载页「已完成」Tab 的 More 菜单只保留「下载设置」

上轮把 More 在所有 Tab 都无条件显示后，「已完成」里也会出现「全部开始 / 全部暂停」。
按需求：在「已完成」筛选页只显示「下载设置」，不显示上面两个批量项。

- `DownloadScreen` 的 `GlassTransformPopup` 内容里：`state.filter != Filter.DONE` 时才
  组合「全部开始」「全部暂停」两个 `GlassPopupItem`，然后始终组合「下载设置」。
- **只隐藏菜单项，不隐藏 More 按钮**：More 的锚点必须一直挂在组合里，
  否则又会回到「锚点 detach → 菜单只剩最后一项」的老问题（上一轮已定位过）。
- 「全部 / 进行中」页三个菜单项保持原样。

### 27.2 附近设备的手机图标改用 PhoneIcon

用户此前要求手机设备使用 `PhoneIcon`，但 `deviceIcon()` 里 `PHONE` / `UNKNOWN`
映射到了 `MiuixIcons.Symbol.Phone`（听筒图标）。改为 `MiuixIcons.Symbol.PhoneIcon`
（引入 `top.yukonga.miuix.kmp.icon.symbol.PhoneIcon`，去掉 `Phone` 的 import）。
`FLIP_PHONE → FlipPhone`、`IPHONE → Iphone`、`TABLET → PadMyDevice`、
`COMPUTER → Computer` 不变。

### 27.3 接收页：删除重复的「二维码配对」行和「接收」卡片

- 删除「本机」组里的 `BasicComponent("二维码配对")` —— 顶栏左上角的 QrCode 按钮
  已经是同一功能的入口（`navigationIcon` → `onOpenQrPage`），重复。
- 删除 `item(key = "receive")` 整个「接收」分组（等待接收 / 开始·停止 / 最近接收）。
  接收页只剩「本机地址」一行。
- ViewModel 中的 `startReceive()/stopReceive()` 及 `receiving/lastReceived` 状态保留
  （不再有界面入口；如需自动接收是后续单独的设计）。

### 27.4 「目录同步」整个功能下线

评估结论：目录同步（阶段 5）是文档里的一个附加实验功能 —— 本地同步目录固定在
`Android/data/.../OmniSync`，只能把新增/修改单向推给对方、不能删除、也没有目录选择器，
普通用户基本用不到；按用户要求彻底删除 App 侧入口与调用链：

- `TransferScreen`：删掉 `item(key = "sync")`（本地同步目录 / 预览差异 / 应用同步）
  以及只给它用的 `changeLabel()`；
- `TransferViewModel`：删掉 `syncRoot / syncChanges / syncPreviewing / syncApplying`
  状态、`refreshSyncRoot() / previewSync() / applySync()`，以及 init 里的 `refreshSyncRoot()` 调用；
- `TransferRepository`：删掉 `syncLocalRoot() / SyncChange / syncPreview() / syncApply()`；
- `OmniNative`：删掉 `syncPreview() / syncApply()` 包装和 `nativeSyncPreview /
  nativeSyncApply` 两个 external 声明。
- Rust 侧 `shared-rust/transfer` 的 `sync` 模块仍被接收路径（`relative_path` 安全校验、
  ManifestRequest）共用，未动协议层；只是 App 不再暴露同步功能。

### 27.5 接收页顶栏折叠状态在切 Tab 后保持（图1 → 图2 回归）

现象：在接收文件页手动向下拖动把顶栏收成小标题（图 1 样式），切到「发送文件」再切回
「接收文件」时顶栏又变回大标题展开态（图 2 样式）。

原因：`rememberTopBarScrollSync` 在 `listState` 变化（切页）后会重算
`target = if (listState.canScrollBackward) heightOffsetLimit else 0f`。
接收页内容很短，拖拽只是 overscroll 收起了顶栏、列表本身 `canScrollBackward == false`，
于是切回来时被强制展开成 0。

修法：给 `rememberTopBarScrollSync` 增加 `expandWhenAtTop: Boolean = true`：
当列表不能向上滚动时，`true`（原行为，应用选择页仍用）→ 展开为 0；
`false`（传输页）→ 保持当前 `heightOffset` 不动。传输页调用处传入 `expandWhenAtTop = false`。
仍保留「`canScrollBackward == true` → 收起」分支，所以「切到滚动过的发送页时顶栏必须收起」
（#24/#25 的修复）不受影响。


## 28. 顶栏 TabRow 材质/阴影对齐 Miuix GlassPage、发送区删手动输入、清理不必要权限（214）

### 28.1 未滚动时 TabRow 不显示玻璃底和阴影

参照 `D:\Android\Clone\Reference Project\miuix\example\shared\...\GlassPage.kt`
里「把 TabRow 放进 `GlassTopAppBar.bottomContent`」的写法：

```kotlin
val contentUnderTopBar = remember(listState, scrollBehavior) {
    computedStateOf { listState.canScrollBackward || scrollBehavior.state.overscrollOffset < -1f }
}
GlassTopAppBar(isContentScrolled = contentUnderTopBar.value, bottomContent = {
    GlassSegmentedTabRow(..., surfaceAlpha = if (contentUnderTopBar) 1f else 0f)
})
```

- 传输页原来用 `scrollBehavior.state.contentOffset` 自己算 `isContentScrolled`，
  且 `GlassSegmentedTabRow` 的 `surfaceAlpha` 固定为 `if (blurEnabled) 1f else 0f` ——
  于是**没滚动时** Tab 条也画着玻璃底 + 阴影。
- 改为 `rememberIsContentScrolled(scrollBehavior, activeListState)`（内部定义与官方
  `contentUnderTopBar` 完全一致：`listState.canScrollBackward || overscrollOffset < -1f`），
  并把 `surfaceAlpha = if (blurEnabled && isContentScrolled) 1f else 0f`。
- 下载页同样处理：它本来已用 `rememberIsContentScrolled(scrollBehavior, currentFilterListState)`
  驱动顶栏按钮，但 TabRow 的 `surfaceAlpha` 还是固定 1f；改为跟随 `isContentScrolled`。
- 效果：内容在顶部（未滚动）时 TabRow 只是纯文字分段条，**不画玻璃材质、不投阴影**；
  内容压到顶栏下方后才升起玻璃材质和阴影。`surfaceAlpha` 归 0 时 GlassTabRow 的
  `glassShadow` 透明度 ramp 同步归 0，阴影自然消失。

### 28.2 传输页发送区不再手动填写对端信息

对端信息只有两个来源：点「附近设备」的某个设备（`applyPeer`）、扫码/粘贴配对码
（`applyPairingCode`）—— 两者都会自动填好地址/端口/指纹。手填输入框既重复又容易
让用户误以为必须手填，按「没什么用就彻底删掉」处理：

- `TransferScreen` 删除 `item(key = "send")`（对端地址 / 对端端口 / 对端指纹三个 `PortRow`），
  以及整个 `PortRow` 私有 composable 和只给它用的 import；
- `TransferViewModel` 删除 `setPeerHost / setPeerPort / setPeerFingerprint`；
- `peerHost / peerPort / peerFingerprint` 状态本身保留（发现与配对会自动写入，发送仍用它们）；
- 「发送文件」按钮保留（选好文件、点过附近设备/扫过码后由它触发发送）。

### 28.3 清理不必要权限

按「代码里没有对应 API 就不该声明」逐条核对后删除：

| 权限 | 结论 |
|---|---|
| `ACCESS_WIFI_STATE` | 全仓库没有 `WifiManager/WifiInfo` 调用，删除 |
| `READ_MEDIA_IMAGES / VIDEO / AUDIO` | 选图走 SAF、系统 Photo Picker 和厂商图库 `ACTION_PICK`，都以 URI 授权访问，不需要读媒体库权限；代码无 `READ_MEDIA` 使用，删除 |
| `WAKE_LOCK` | 全仓库没有 `WakeLock.acquire`，删除 |

保留（都有真实调用方）：

- `INTERNET`：下载 / 传输
- `ACCESS_NETWORK_STATE`：`NetworkProfile` 用 `ConnectivityManager.getNetworkCapabilities`
- `ACCESS_LOCAL_NETWORK`：Android 17+ 局域网传输
- `CAMERA`：扫码配对
- `POST_NOTIFICATIONS`：下载/传输前台服务通知
- `QUERY_ALL_PACKAGES`：应用发送的已安装应用列表
- `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC`：下载/传输前台服务
- `RECEIVE_BOOT_COMPLETED`：`BootResumeReceiver` 开机恢复未完成下载


## 29. 顶栏 / Tab 与首项卡片的间距收紧（去掉重复的 12.dp）（215）

用户截图反馈四处间距太远：下载页 Tab → 任务卡片、转换记录页大标题 → 卡片、
传输页 Tab →「本机」分组标题、传输页 Tab → 发送来源卡片。

对照 Miuix 官方示例：

- `example/shared/.../GlassPage.kt`：`contentPadding = pageContentPadding(innerPadding)`
  —— top 只有 `innerPadding`（顶栏含 bottomContent 的总高度），**没有再加 12.dp**。
  与顶栏的留白由第一项自己负责：`SmallTitle` 自带 `PaddingValues(28.dp, 8.dp)`；
  卡片组自己 `.padding(bottom = 12.dp)`（无标题的首组用 `outerTopPadding = 12.dp`）。
- `example/shared/.../SettingsPage.kt` 的 `groupedCardItems` 同理：首组 `outerTopPadding = 12.dp`，
  后续组 0；`SmallTitle` 与 `Card` 之间没有额外 Spacer。

我们此前的 `pageTopPadding(innerPadding)` 是 `innerPadding + 12.dp`，而各页首项又各自带了
顶部间距（首张 `Card` 的 `padding(top = GroupGutter)` = 12.dp，或 `SmallTitle` 的内置 8.dp），
于是叠加成 28~32.dp。

修改：

- `core/.../PageContentPadding.kt`：`pageTopPadding(innerPadding)` 只返回
  `innerPadding.calculateTopPadding()`，删除 `PageTopCardGap = 12.dp`（与 Miuix 示例一致）。
- `HomeScreen.InputCard`、`ConvertScreen.SourceCard`：它们原来没有顶部间距，去掉全局 +12 后
  会贴到顶栏，改成卡片自己 `.padding(top = GroupGutter)`（12.dp），与改前视觉一致（4+12=16dp）。
- 其余页面首项本来就自带顶部间距，不再重复：
  - 下载页首个 `TaskCard` 的 `padding(top = GroupGutter)`：Tab 底 8 + 12 = 20.dp（原 32）；
  - 转换记录页首个 `ConvertRecordCard` 的 `padding(top = GroupGutter)`：顶栏底 4 + 12 = 16.dp（原 28）；
  - 传输页接收 Tab 首项 `SettingsGroup("本机")`：Tab 底 8 + `SmallTitle` 顶部 8 = 16.dp（原 28）；
  - 传输页发送 Tab 首项 `TransferSourceCard`（无自带顶部 padding）：只剩 Tab 底 8.dp（原 20）。
- 顶栏 `bottomContent` 的 TabRow 下边距仍为 8.dp，未改成 12.dp（用户反馈是偏远，不宜再加）。
- 设置页、关于页等同样走 `pageTopPadding`，首项均为 `SettingsGroup`（`SmallTitle` 自带 8.dp），
  间距同步收紧 12.dp，与 Miuix `GlassPage` 的节奏一致。


## 30. 按 Miuix example 原始数值对齐卡片与标题 / Tab 的间距（216）

上一版（215）只是去掉了 `pageTopPadding` 里多出来的 12.dp，但各页的 TabRow 底部
仍沿用我们自己的 8.dp，首项卡片的顶部也有 0 / 12 不一致的情况，和 example 源码不一致。
这次直接照 example 的两个文件落数值：

### 参考来源

1. `example/shared/.../GlassPage.kt`（TabRow 在 TopAppBar 的 `bottomContent`）：
   ```kotlin
   GlassPageTabRows(
       modifier = Modifier
           .padding(horizontal = horizontalPadding)          // 12.dp
           .padding(top = 6.dp, bottom = 12.dp),
   )
   ```
   `LazyColumn(contentPadding = pageContentPadding(innerPadding))`（top 只有 innerPadding），
   首项是 `SmallTitle`（默认 `InsideMargin = PaddingValues(28.dp, 8.dp)`），随后
   `Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp))`
   —— 卡片没有 top padding，标题到卡片就是 `SmallTitle` 自带的 8.dp。
2. `example/shared/.../SettingsPage.kt`：没有 SmallTitle 的首个卡片组
   `groupedCardItems(outerTopPadding = 12.dp, outerBottomPadding = 12.dp)`；
   后续带 `SmallTitle` 的组 `outerTopPadding = 0.dp`（标题自带上下 8.dp）。
3. `SmallTitle.kt`：`SmallTitleDefaults.InsideMargin = PaddingValues(28.dp, 8.dp)`。

### 应用

- `DownloadScreen`、`TransferScreen` 的顶栏 `GlassSegmentedTabRow` modifier：
  `.padding(horizontal = GroupGutter /* 12.dp */).padding(top = 6.dp, bottom = 12.dp)`
  （之前是 horizontal 12 + bottom 8，没有 top 6）。
- `pageTopPadding(innerPadding)` 维持 215 的 `innerPadding.calculateTopPadding()`（不加值）。
- 首项带 `SmallTitle` 的分组（接收页「本机」、设置页等）：标题由 `SmallTitle` 自带
  上 8 / 下 8；标题到卡片 = 8.dp。Tab → 「本机」= `12（Tab 底）+ 8（SmallTitle 顶）= 20.dp`
  （与 GlassPage 完全一致）。
- 首项是无标题卡片组：由卡片自己 `padding(top = GroupGutter /* 12.dp */)` 承担
  （同 SettingsPage 的 `outerTopPadding = 12.dp`）：
  - 下载页首个 `TaskCard`（215 已有）：Tab → 卡片 = 12 + 12 = **24.dp**；
  - 转换记录页首个 `ConvertRecordCard`（215 已有）：顶栏底 4 + 12 = **16.dp**；
  - 发送页 `TransferSourceCard` 与「已选」态的 `PickedSourceCard`：本次补上
    `.padding(top = GroupGutter)`，Tab → 卡片 = 12 + 12 = **24.dp**；
  - 首页 `InputCard`、转换页 `SourceCard`：215 已补 top 12（16.dp）。
- 卡片自身：`horizontal = 12.dp`、`bottom = 12.dp`、无 top padding（`SettingsGroup`
  与各页的 `Card` 已符合）。

最终与 example 完全一致的节奏：

| 位置 | 公式 | 值 |
|---|---|---|
| SmallTitle → Card | SmallTitle 自带下边距 | 8.dp |
| TabRow（在 TopAppBar.bottomContent）→ 首个 SmallTitle | Tab bottom 12 + SmallTitle top 8 | 20.dp |
| TabRow → 首个无标题卡片组 | Tab bottom 12 + 首组 outerTopPadding 12 | 24.dp |
| 顶栏大标题 → 首个无标题卡片组（转换记录） | 顶栏底部 4 + 首组 outerTopPadding 12 | 16.dp |
| 上一张卡 → 下一个 SmallTitle | Card bottom 12 + SmallTitle top 8 | 20.dp |


## 31. 打开已不存在的资源时统一提示「当前资源不存在」（217）

用户截图：点已完成下载列表里的条目，底部弹出「没有可以打开该文件的应用」。
原因是文件其实已经被清理 / 删掉了，但 `openWithSystem` 直接 `ACTION_VIEW`：
- 系统找不到能处理这个 uri 的 Activity → 走进「没有可以打开该文件的应用」；
- 之前只在 `uriString.isBlank()` 时提示「文件地址为空，可能已被清理」。

修改 `core/.../ui/util/OpenWithSystem.kt` 的 `openWithSystem(context, uriString)`：

- 先用 `localFileExists(context, uri)`（`content://` 用 `openAssetFileDescriptor` 探活，
  `file://` / 路径用 `File.exists()`，异常按不存在）判断资源是否还在；
- `uriString` 为空 / 解析失败 / 资源不存在 → Toast **「当前资源不存在」** 并 return；
- 资源存在但系统没有可接收 `ACTION_VIEW` 的应用 → 保留原提示「没有可以打开该文件的应用」。

同时把下载页分享路径 `shareTask` 里旧的「该资源不存在」也统一成「当前资源不存在」。
所有调用方（下载列表卡片点击/封面点击、转换记录产物点击、转换源文件点击）都走
`openWithSystem`，因此一并生效。


## 32. 全局补齐「首个无标题卡片组」的 12.dp 顶部间距（218）

用户截图：「选择应用」页的大标题与下面第一张应用卡片贴得太近，要求全局优化。

原因：215 把 `pageTopPadding` 收紧为只返回 `innerPadding`（对齐 Miuix example）后，
顶栏下方只剩 `TopAppBarDefaults.LargeTitleBottomPadding`（4.dp），而 Miuix example
里没有 `SmallTitle` 的**首个分组**需要自己带 `outerTopPadding = 12.dp`
（`SettingsPage` 的 `groupedCardItems(outerTopPadding = 12.dp)`）。
之前只给首页 / 转换页 / 下载页 / 转换记录页 / 发送页补了，几页漏了：

- `TransferAppPickerScreen`：`AppRowCard` 的第一行没有 top padding，且整组没有
  bottom padding → 补 `.padding(top = if (isFirst) GroupGutter else 0.dp)` 与
  `.padding(bottom = if (isLast) GroupGutter else 0.dp)`（与下载页 / 转换记录页一致）；
  加载占位 Card 补 `.padding(top = GroupGutter)`。
- `TransferAboutScreen`：首个说明 Card 补 `.padding(top = GroupGutter)`。

全量核对过的清单（顶栏 → 首项）：
- SettingsGroup 开头（SettingsScreen / SettingsSubScreens / ThemeSettings 的组 /
  TransferHistory / TransferQr / TransferScreen 接收）：`SmallTitle` 自带 8.dp → 4+8=12；
  Tab 页则为 12(Tab bottom)+8=20，与 GlassPage 一致；
- 直接以 Card 开头（Home InputCard、Convert SourceCard、ConvertRecords 首个、Download 首个、
  Transfer 发送来源卡、TransferAbout、TransferAppPicker）：卡片自己 top = 12.dp → 4+12=16；
  Tab 页（Download / Transfer 发送）则为 12(Tab bottom)+12=24；
- ThemeSettings 首项是带 `padding(top = 8.dp)` 的模式预览 Row（8+4=12），无需改；
- AboutScreen 是自定义 logo 头部 + `LogoListGap`，不适用本条。

因此「卡片与标题」「卡片与 Tab」现在在所有列表页都是同一套 example 数值，不再有某页
漏加导致的过近 / 偏远。


## 33. 「选择应用」多选态保留搜索 / 排序 / 过滤（219）

之前长按应用进入多选后，顶栏右侧由 `SelectionTopBar.Actions` 切到只剩「全选」，
搜索、排序、更多（系统应用/框架/Overlay 过滤）全部消失，用户无法在多选过程中再找应用。

修改：

- `core/.../SelectionComponents.kt` 的 `SelectionTopBar.Actions` 增加
  `keepNormalActionsInSelection: Boolean = false`：
  - 默认 false → 行为不变（下载页 / 转换记录页多选仍只有全选）；
  - true → 多选态渲染 `TopBarActionRow { GlassTopBarSelectAllAction(...); normalActions() }`
    （全选 + 普通动作同一行，按钮间距沿用 TopBarActionRow 的 8.dp）。
- `TransferAppPickerScreen` 调用 `topBar.Actions(keepNormalActionsInSelection = true)`：
  多选态顶栏 = 全选 + 搜索 + 排序 + 更多，全部可用。
- 多选态下点搜索：`AppSearchOverlay` 新增 `selectionMode` / `isChecked` 参数；
  搜索结果的行改成显示勾选框，点击只切换勾选（不提交、不关闭搜索浮层），
  可以连续搜索多个应用加入同一批发送列表；普通态点搜索结果仍是直接提交并返回。
- 排序 / 过滤菜单、`selection.selectedKeys` 与排序过滤后的 `selectableKeys` 均不受影响：
  切换排序/过滤时选中集合保留，全选按当前可见列表计算。

搜索结果行仍按 `matched` 的 `packageName` 作为 key；选中态由
`selectedKeys[app.packageName] == true` 注入，和主列表完全同一份状态。


## 34. 选择应用：修复多选切换后玻璃悬浮按钮动画异常 + 全选移入 More 菜单（220）

### 34.1 长按切换后「收回」动画没有悬浮控件 / 未变化按钮重复播动画

原因（219 引入）：`topBar.Actions(keepNormalActionsInSelection = true)` 仍然把
搜索 / 排序 / 更多包在 `TopBarStateContent`（AnimatedContent）里。长按进多选时
state 0 → 1，AnimatedContent 会**同时组合新旧两棵子树**：

- 未变化的搜索 / 排序 / 更多图标会被重新组合并重播一遍缩放淡入动画；
- 排序 / 更多按钮带同一个 `GlassPopupAnchor`（`sortAnchor` / `moreAnchor`），
  新旧两个实例同时向它写 `surface` / 坐标。旧实例销毁时
  `GlassButtonSurface` 的 `DisposableEffect` 把 `anchor.surface = null`、
  `GlassPopupAnchorNode.onDetach` 清掉容器坐标；存活实例不会重跑 SideEffect
  → 菜单「收回」（collapsing 回按钮）动画时 anchor 没有 surface，看不到悬浮玻璃按钮。

修法：`TransferAppPickerScreen` 不再用 `topBar.Actions`（它的多选态本来是「只显示全选」
或「全选 + 普通动作」的动画容器）；把 `TopBarActionRow { 搜索 / 排序 / 更多 }`
直接写在 `GlassTopAppBar.actions` 槽里。这三个按钮在长按切换多选时**组合位置不变、
不会被销毁重建** → 不重复播动画，anchor 的 surface/坐标不被清空，收回动画正常。
同时把 219 给 `SelectionTopBar.Actions` 加的 `keepNormalActionsInSelection` 参数
删除（回到原样，下载页 / 转换记录页仍用 `topBar.Actions` 的默认「多选态显示全选」）。
`SelectionComponents.kt` 里补了注释提醒：带 `glassPopupAnchor` 的动作不要放进
AnimatedContent 的普通动作槽。

### 34.2 去掉顶栏全选按钮，全选合并进 More 菜单

- 「选择应用」的多选态不再显示顶栏「全选」按钮；
- 右侧 More 的 `GlassIconDropdownMenu` entries 改成 `buildList`：
  - 第一组：三个过滤开关（显示系统应用 / 显示系统框架应用 / 显示 Overlay 应用），不变；
  - 仅当 `selection.selectionMode == true`（长按进入多选后）才追加第二组
    `DropdownEntry`；两组之间由 `GlassIconDropdownMenu` 自动画 `GlassMenuDivider` 分割线；
  - 第二组两项：**「全部选择」** —— 把当前筛选/排序后的可见应用（`apps`）全部选中
    （只增不减，隐藏的已选项保留）；**「全部反选」** —— 当前可见应用里已选的取消、
    未选的选上（隐藏的已选项保留）。点完都关闭菜单。
- 排序 / 搜索 / 更多这些普通动作始终在原位；219 的「多选态搜索结果显示勾选框、
  点击只切换勾选不关闭搜索」保持不变。


## 35. 下载页 / 转换记录页空状态：统一图标占位 + 文案优化（221）

参照用户提供的系统「无内容」占位图（浅灰圆角方块 + 白色箭头图标 + 一行主文案）。

新增共享组件 `core/.../CommonComponents.kt` 的 `EmptyPlaceholder`：

- 64dp 圆角方块（圆角 18dp），底色 `onSurface` 20% 叠加（明暗主题自动反相）；
- 方块中央 32dp 图标，tint 用 `surface`（深色主题下即为深色，与参考图一致）；
- 方块下 16dp：主文案（`title4`，`onSurfaceVariantSummary`，居中）；
- 可选副文案（`footnote1`，同色更小），与主文案间距 6dp。

两处空状态改为复用该组件：

- 下载页 `EmptyState`（`DownloadScreen.kt`）：图标用 **`MiuixIcons.Symbol.FileDownloads`**。
  文案按筛选页区分：
  - 全部：「暂无下载任务」/「在首页粘贴作品链接，即可开始下载」
  - 进行中：「没有正在进行的下载」/「正在下载的任务会显示实时进度」
  - 已完成：「还没有已完成的任务」/「下载完成的文件会保存在这里，点按即可打开」
- 转换记录页 `EmptyRecords`（`ConvertRecordsScreen.kt`）：图标用 **`MiuixIcons.Symbol.Item`**。
  文案：「暂无转换记录」/「在「转换格式」页选择文件并开始转换，完成的记录会出现在这里」。

两页用同一个组件，避免以后图标/字号/间距再次分叉；`fillParentMaxHeight` 的居中由
调用方仍保持（`EmptyPlaceholder` 内部 `verticalArrangement = Center`）。


## 36. 空状态改为直接使用 Miuix 图标本身（不再自绘底块）（222）

221 用「自绘灰色圆角方块 + 里面放 32dp 图标」来模仿参考图，但 `FileDownloads`
本身就是一个**完整的圆角方块字形**（外轮廓方块 + 内部镂空箭头），于是变成
「灰方块里套灰方块 + 箭头」，和参考图（灰方块 + 镂空箭头）差很远。

修正：删除自绘的方块容器，直接把 Miuix 图标按灰色着色：

- `EmptyPlaceholder` 只保留一个 `MiuixIcon(imageVector = icon, tint = onSurface 20%,
  modifier = Modifier.size(56.dp))`，图标下面 18dp 主文案（`title4`）+ 6dp 副文案
  （`footnote1`）。
- `FileDownloads` / `Item` 的镂空部分会露出页面背景色 → 效果就是参考图的
  「浅灰方块 + 白色箭头」。明暗主题随 `onSurface` 自动反相。
- 下载页空状态 `MiuixIcons.Symbol.FileDownloads.toImageVector(defaultSize = 56.dp)`；
  转换记录页 `MiuixIcons.Symbol.Item.toImageVector(defaultSize = 56.dp)`。
- 删掉自绘方块的三个尺寸常量（`EmptyIconBoxSize/EmptyIconCorner/EmptyIconGlyphSize`），
  只留 `EmptyIconSize = 56.dp`。


## 37. 空状态图标放大到与参考图一致、收紧图标与文案间距（223）

用户反馈：222 的空状态图标看起来比参考图小，图标与下方文案间距也偏远。
把参考图（迅雷「下载管理」空状态，1373px 宽截图）和我们的实现按同一像素密度换算对比：

| 项 | 参考图 | 222 实现 | 223 调整 |
|---|---|---|---|
| 图标可见方块 | 166px ≈ 49.8dp | 56dp 盒子 → 字形 56×932/1330 = **39.2dp** | 盒子 **72dp** → 字形 72×932/1330 = **50.4dp** |
| 图标底 → 文案顶 | 75px ≈ 22.5dp | (56−39.2)/2 + 18 + 行首 ≈ 29dp | (72−50.4)/2 + **9dp** + 行首 ≈ 23dp |
| 文案 | title4 18sp | title4 18sp | 不变 |

说明：`MiuixIcons.Symbol.FileDownloads` / `Item` 的 VariableSymbol em 高 1330、
字形方块 932 单位，`toImageVector(defaultSize)` 的 defaultHeight 就是 em 高，
所以可见方块 = defaultSize × 932/1330。要让方块到 50dp，defaultSize 需要 ~72dp
（之前 56dp 只有 39dp，确实偏小）。

修改：

- `CommonComponents.kt`：`EmptyIconSize` 56dp → **72dp**；图标下方 `Spacer` 18dp → **9dp**。
- `DownloadScreen.kt` / `ConvertRecordsScreen.kt`：`toImageVector(defaultSize = 56.dp)`
  → `72.dp`（`Modifier.size(EmptyIconSize)` 与之同值，ContentScale.Fit 下 1:1 绘制）。
- 图标与文案间距现在 ≈ 22~23dp，与参考图的 22.5dp 一致。
