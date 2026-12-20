# 13 构建与 CI 报告

## 本次构建命令与产物

- `:app:assembleRelease` → `D:\Android\Apk\Release\Omni-1.0.0(184).apk`（17.849 MB）；
  `version.properties` 回写 184。
- `:app:assembleDebug` → `D:\Android\Apk\Debug\Omni-1.0.0(185)-debug.apk`（55.35 MB 对应的 `app-debug.apk`）；
  `version.properties` 回写 185。
- `:app:bundleRelease` → `app/build/outputs/bundle/release/app-release.aab`（20,312,000 B）。
- Release 签名沿用仓库既有工作流（`AshCrest.jks`，SHA-256 `7ad79703…442aad`）；未改动签名配置。
- ABI 仅 arm64-v8a；`.so` 12 个（FFmpegKitNext 9 个 + Rust 1 个 + androidx graphics.path + datastore shared counter）。

## CI 现状（`.github/workflows/ci.yml`）

- 单工作流 `Android CI`（未新增重复工作流）：
  - job `ffmpeg-kit-next`：在 ubuntu-24.04 上 `./android.sh` 构建 FFmpegKitNext 9.0.2 AAR（arm64-v8a，
    lame/libvpx/opus/libvorbis/libaom/libwebp/android-media-codec），cache 命中则跳过；上传 artifact。
  - job `build`：下载 AAR → 解压到 `third_party/maven` → JDK 25 → Rust stable + aarch64 target →
    Cargo cache → Gradle setup → (此前的) guard → Rust tests → 单元测试 → 构建/签名 Debug/Release APK → 上传 artifacts。
- 此前修改的 concurrency：main push 按 sha 分组互不取消；PR 仍按 ref 取消旧运行。
- 本次优化**未改 CI 配置**；推送分支后将创建 PR 并等待 PR 上的 CI 结果（见最终报告/PR 状态）。
- 本地验证已通过 `cargo test`、291（267 JVM + 49 Rust = 316 项）与 41 设备测试。

> 未在 CI 上运行的验证：CI 是 ubuntu 环境（本机为 Windows），本次改动为 Kotlin 层，跨平台风险低；
> 以 PR CI 结果为准。
