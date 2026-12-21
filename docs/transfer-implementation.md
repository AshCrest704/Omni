# 文件传输实施记录（阶段 1）

> 对应需求文档：`Omni_Android_Windows_File_Transfer_Technical_Design.md` v1.1
> 状态：**阶段 1 已实现并通过跨端实测**；阶段 2 起尚未开始。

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

## 2. 尚未实现（按文档顺序的后续阶段）

1. **局域网自动发现**（mDNS/DNS-SD）、**二维码配对**、手动地址扫描
2. **互联网连接**：rendezvous 信令、STUN、ICE/NAT 穿透、TURN 类加密中继
3. **配对/信任设备管理**、后台自动接收策略（仅 Wi-Fi / 计量 / 仅充电、大小上限）
4. **多文件、文件夹、群发、P2P 多节点分发**
5. **目录增量同步与双向同步**（冲突预览、恢复）
6. **Windows 桌面 UI**（WinUI 3 + .NET，当前仅有 CLI 联调工具）
7. **进度/速度/剩余时间实时 UI**、暂停/继续/取消按钮（当前为会话级）
8. Android 前台传输服务与通知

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

覆盖：协议帧往返、Hello 版本校验、身份指纹一致性/唯一性、私钥不外泄（Debug 不含
`PRIVATE KEY`）、TLS 配置构建、分块收发往返、校验失败不产出成品、偏移续传。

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
