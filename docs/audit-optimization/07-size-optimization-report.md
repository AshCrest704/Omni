# 07 安装包体积优化报告

## 体积基线（优化前，release 183 / debug / AAB）

| 指标 | 数值 |
|---|---:|
| Release APK | 18 719 655 B（17.852 MB） |
| Debug APK | 66 378 823 B（63.304 MB） |
| AAB | 20 375 381 B（19.431 MB） |
| DEX（release，解压后） | 4 827 580 B（单个 classes.dex） |
| res（解压后） | 467 502 B |
| resources.arsc | 100 356 B |
| Native 解压后合计 | 26 637 336 B |
| Native 压缩后合计 | 13 337 141 B |
| Rust `.so`（libomni_native.so） | 709 672 B（解压后） |
| FFmpeg 相关 `.so`（解压后） | libavcodec 17 859 416；libavformat 3 181 088；libavfilter 2 913 648；libswscale 649 152；libavutil 569 280；libffmpegkit 568 048 等 |

## 已实施

1. 依赖清理（见 02）：删除未使用直接依赖、收紧 core Timber、删 debug ui-tooling（3 个模块）、补缺失声明。
2. 删除已跟踪 `tools/__pycache__/*.pyc`，`.gitignore` 加 `__pycache__/`、`*.pyc`。
3. 死代码精简（04）：删除了数个小常量/字段/重复替换（对 DEX 影响极小）。

## 优化后实测（release 184）

| 指标 | 优化前 | 优化后 | 变化 |
|---|---:|---:|---:|
| Release APK | 18 719 655 B | 18 716 221 B | **−3 434 B（−0.018%）** |
| Debug APK | 66 378 823 B | 58 040 255 B | **−8 338 568 B（−12.56%）** |
| AAB | 20 375 381 B | 20 312 000 B | **−63 381 B（−0.31%）** |
| DEX（release 解压） | 4 827 580 B | 4 828 500 B | +920 B |
| res | 467 502 B | 467 502 B | 0 |
| resources.arsc | 100 356 B | 98 868 B | −1 488 B |
| Native 解压合计 | 26 637 336 B | 26 637 160 B | −176 B |
| Native 压缩合计 | 13 337 141 B | 13 337 003 B | −138 B |

## 结论（重要，如实记录）

- **Release APK 几乎没有变化（−3.4 KB / −0.018%）**。原因：R8 + 资源压缩原本就已开启并充分生效（release dex 4.8 MB
  已是从 51 MB debug dex 压缩后的结果）；本次删除的直接依赖本就通过 core 的 `api` 传递存在，产物不变；
  新增的少量守卫代码（DAO 查询等）抵消了删掉的常量。
- **Debug APK −8.34 MB（−12.56%）** 来自 3 个模块删除 `debugImplementation(ui-tooling)`（源码无 `@Preview`）。
  这只影响 debug 包体积，不影响 release 分发。
- **AAB −63 KB（−0.31%）**，与 release APK 一致，属噪声量级。

## 未实施的体积候选及原因

| 候选 | 预估收益 | 不做的原因 |
|---|---|---|
| 裁剪 FFmpeg 组件（解码器/编码器/滤镜/协议） | 最大（libavcodec 17 MB 未压缩） | 任务书明确禁止未完成全量转换回归就裁剪；需重编 AAR（CI 约 20 分钟）并全格式回归，风险高；本次无全格式回归样本 |
| 收窄 proguard 宽 keep / 去重 dontwarn（Hilt/OkHttp/Coil/Coroutines） | 小 | 需在 R8 release 包上做启动/Hilt/序列化/TLS/Coil/JNI 全链路回归；当前无法证明安全，风险>收益 |
| R8 full mode / 额外 optimize 配置 | 小~中 | 仓库历史已主动移除 fullMode（本机构建速度）；未经验证不恢复 |
| Rust opt-level 调整（z→s/3） | 数十 KB 级 | 当前 z + LTO + strip 已 709 KB；改 3 可能增大 .so 且需重测性能，收益微小 |
| ABI 拆分/AAB 分发 | 0 | 已仅 arm64-v8a，无冗余 ABI |

## 天然约束（保留）

- `jniLibs.useLegacyPackaging=true`：FFmpegKitNext 要求，.so 以压缩存储 + 安装时解压；APK 因此较小
  （native 压缩 13.3 MB vs 解压 26.6 MB），安装后代码空间较大（见 08）。不可改为非压缩：APK 会显著增大。
