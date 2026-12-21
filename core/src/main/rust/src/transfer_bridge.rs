//! 文件传输的 JNI 入口。
//!
//! ## 为什么只暴露「小而稳定」的同步接口
//!
//! 传输过程涉及长连接、进度回调与取消，跨 JNI 做回调桥接成本高且容易泄漏
//! 全局引用。阶段 1 先把**单次、可阻塞**的操作放到 Rust：
//!
//! - `nativeTransferIdentity()` → 生成本机身份，返回 `指纹|证书PEM|私钥PEM`
//!   （由 Kotlin 存入私有目录；私钥不出设备）；
//! - `nativeTransferServe(bindAddr, destDir, fingerprint, deviceName)` →
//!   阻塞监听并完成**一次**接收，成功返回 `文件名|大小|sha256`；
//! - `nativeTransferSend(addr, serverFingerprint, filePath, deviceName)` →
//!   发送一个文件，成功返回 `ok`。
//!
//! Kotlin 侧在 IO 线程调用它们，进度由「任务开始/结束」粒度承担；
//! 细粒度进度与断点续传 UI 在后续阶段通过回调注册表增量补上。
//!
//! 这些函数都在 `catch_unwind` 内，panic 不会跨 FFI；错误统一用 `ERR_*` 负数，
//! 失败时通过 `nativeTransferLastError()` 取中文原因（线程局部，调用后清空）。

use std::cell::RefCell;

use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jint, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::error::{ERR_INTERNAL, ERR_INVALID_ARG};

thread_local! {
    /// 最近一次传输错误的中文描述（仅本线程；读取后清空）。
    static LAST_ERROR: RefCell<Option<String>> = const { RefCell::new(None) };
}

/// 错误码：传输失败（详见 `nativeTransferLastError`）。
const ERR_TRANSFER: i32 = -12;

fn set_error(msg: impl Into<String>) -> i32 {
    LAST_ERROR.with(|c| *c.borrow_mut() = Some(msg.into()));
    ERR_TRANSFER
}

fn jstring_to_string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    env.get_string(s).ok().map(|v| v.into())
}

/// 在独立线程里跑一个 tokio 运行时（JNI 调用是阻塞的，Kotlin 侧在 IO 线程调用）。
fn block_on<F: std::future::Future<Output = Result<String, String>>>(fut: F) -> Result<String, String> {
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|e| format!("创建运行时失败：{e}"))?;
    rt.block_on(fut)
}

/// `nativeTransferIdentity(): String`
///
/// 生成一份新的设备身份，返回 `指纹|证书PEM|私钥PEM`（`|` 分隔，PEM 内不含 `|`）。
/// 失败返回 null。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferIdentity(
    mut env: JNIEnv,
    _this: JObject,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        match omni_transfer::identity::Identity::generate() {
            Ok(id) => {
                let payload = format!("{}|{}|{}", id.fingerprint(), id.cert_pem, id.key_pem);
                match env.new_string(payload) {
                    Ok(s) => s.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Err(e) => {
                set_error(format!("生成设备身份失败：{e}"));
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferServe(bindAddr, destDir, certPem, keyPem, deviceName): String`
///
/// TLS 服务端：阻塞等待**一个**连接并完成一次接收。
/// 成功返回 `文件名|大小|sha256`；失败返回 null（原因见 `nativeTransferLastError`）。
///
/// `confirm` 策略：阶段 1 由 Kotlin 侧在调用前弹确认（同步等待用户决定），
/// 因此这里收到 Offer 即按「已确认」处理；`allowOverwrite=false` 由 Rust 强制执行。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferServe(
    mut env: JNIEnv,
    _this: JObject,
    bind_addr: JString,
    dest_dir: JString,
    cert_pem: JString,
    key_pem: JString,
    device_name: JString,
    trusted_fingerprints: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(bind), Some(dest), Some(cert), Some(key), Some(name), Some(trusted)) = (
            jstring_to_string(&mut env, &bind_addr),
            jstring_to_string(&mut env, &dest_dir),
            jstring_to_string(&mut env, &cert_pem),
            jstring_to_string(&mut env, &key_pem),
            jstring_to_string(&mut env, &device_name),
            jstring_to_string(&mut env, &trusted_fingerprints),
        ) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        // 逗号分隔的已信任客户端指纹；空串 = 配对模式（仍要求客户端证书）
        let trusted_list: Vec<String> = trusted
            .split(',')
            .map(str::trim)
            .filter(|s| s.len() == 64)
            .map(|s| s.to_ascii_lowercase())
            .collect();

        let fut = async move {
            let identity = identity_from_pem(&cert, &key)?;
            let (listener, addr) = omni_transfer::server::listen(&bind, &identity)
                .await
                .map_err(|e| format!("监听 {bind} 失败：{e}"))?;
            let _ = addr;
            let config = omni_transfer::server::ReceiveConfig {
                dest_dir: std::path::PathBuf::from(dest),
                device_name: name,
                trusted_client_fingerprints: trusted_list,
                allow_overwrite: false,
                confirm: Box::new(|_offer| {
                    Some(omni_transfer::server::Decision::Accept { offset: 0 })
                }),
            };
            let got = omni_transfer::server::accept_one(&listener, &identity, &config)
                .await
                .map_err(|e| format!("接收失败：{e}"))?;
            Ok(format!("{}|{}|{}", got.file_name, got.size, got.sha256))
        };

        match block_on(fut) {
            Ok(out) => match env.new_string(out) {
                Ok(s) => s.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(e) => {
                set_error(e);
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferSend(addr, serverFingerprint, filePath, deviceName): Int`
///
/// TLS 客户端：按指纹钉扎校验服务端，发送一个文件。
/// 成功返回 0，失败返回 `ERR_TRANSFER`（原因见 `nativeTransferLastError`）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferSend(
    mut env: JNIEnv,
    _this: JObject,
    addr: JString,
    server_fingerprint: JString,
    file_path: JString,
    device_name: JString,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(addr), Some(fp), Some(path), Some(name)) = (
            jstring_to_string(&mut env, &addr),
            jstring_to_string(&mut env, &server_fingerprint),
            jstring_to_string(&mut env, &file_path),
            jstring_to_string(&mut env, &device_name),
        ) else {
            set_error("参数不合法");
            return ERR_INVALID_ARG;
        };

        let fut = async move {
            let identity = omni_transfer::identity::Identity::generate()
                .map_err(|e| format!("生成临时身份失败：{e}"))?;
            omni_transfer::server::send_one(
                &addr,
                &fp,
                &identity,
                &name,
                std::path::Path::new(&path),
            )
            .await
            .map_err(|e| format!("发送失败：{e}"))?;
            Ok("ok".to_string())
        };

        match block_on(fut) {
            Ok(_) => 0,
            Err(e) => set_error(e),
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

/// `nativeTransferLastError(): String`
///
/// 取本线程最近一次传输失败的中文原因（读取后清空）；没有则返回空串。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferLastError(
    mut env: JNIEnv,
    _this: JObject,
) -> jstring {
    let msg = LAST_ERROR.with(|c| c.borrow_mut().take()).unwrap_or_default();
    match env.new_string(msg) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// `nativeTransferFingerprint(certPem): String?`
///
/// 由证书 PEM 计算 SHA-256 指纹（小写 hex）；解析失败返回 null。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferFingerprint(
    mut env: JNIEnv,
    _this: JObject,
    cert_pem: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let Some(pem) = jstring_to_string(&mut env, &cert_pem) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        match pem_block_to_der(&pem) {
            Some(der) => match env.new_string(omni_transfer::identity::sha256_hex(&der)) {
                Ok(s) => s.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            None => {
                set_error("证书 PEM 解析失败");
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferPairingCode(host, port, fingerprint, deviceName): String?`
///
/// 生成配对码（二维码内容）：`omni://pair?v=1&h=..&p=..&f=..&n=..`。
/// 失败返回 null。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferPairingCode(
    mut env: JNIEnv,
    _this: JObject,
    host: JString,
    port: jint,
    fingerprint: JString,
    device_name: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(host), Some(fp), Some(name)) = (
            jstring_to_string(&mut env, &host),
            jstring_to_string(&mut env, &fingerprint),
            jstring_to_string(&mut env, &device_name),
        ) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        if port <= 0 || port > 65535 {
            set_error("端口不合法");
            return std::ptr::null_mut();
        }
        if let Err(e) = omni_transfer::pairing::validate_fingerprint(&fp) {
            set_error(format!("指纹不合法：{e}"));
            return std::ptr::null_mut();
        }
        let payload =
            omni_transfer::pairing::PairPayload::new(&host, port as u16, &fp, &name);
        match env.new_string(payload.encode()) {
            Ok(s) => s.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferParsePairingCode(code): String?`
///
/// 解析配对码，返回 `host|port|fingerprint|deviceName`；非法返回 null。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferParsePairingCode(
    mut env: JNIEnv,
    _this: JObject,
    code: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let Some(text) = jstring_to_string(&mut env, &code) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        match omni_transfer::pairing::PairPayload::decode(&text) {
            Ok(p) => {
                let out = format!("{}|{}|{}|{}", p.host, p.port, p.fingerprint, p.device_name);
                match env.new_string(out) {
                    Ok(s) => s.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Err(e) => {
                set_error(format!("配对码解析失败：{e}"));
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}


/// `nativeTransferServeMulti(bindAddr, destDir, certPem, keyPem, deviceName, trusted): String?`
///
/// 一次会话接收**多个**文件（阶段 3）。成功返回 `名字|大小|sha256` 多行；
/// 失败返回 null（原因见 `nativeTransferLastError`）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferServeMulti(
    mut env: JNIEnv,
    _this: JObject,
    bind_addr: JString,
    dest_dir: JString,
    cert_pem: JString,
    key_pem: JString,
    device_name: JString,
    trusted_fingerprints: JString,
    allow_overwrite: jboolean,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let allow_overwrite = allow_overwrite != 0;
        let (Some(bind), Some(dest), Some(cert), Some(key), Some(name), Some(trusted)) = (
            jstring_to_string(&mut env, &bind_addr),
            jstring_to_string(&mut env, &dest_dir),
            jstring_to_string(&mut env, &cert_pem),
            jstring_to_string(&mut env, &key_pem),
            jstring_to_string(&mut env, &device_name),
            jstring_to_string(&mut env, &trusted_fingerprints),
        ) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        let trusted_list: Vec<String> = trusted
            .split(',' )
            .map(str::trim)
            .filter(|s| s.len() == 64)
            .map(|s| s.to_ascii_lowercase())
            .collect();

        let fut = async move {
            let identity = identity_from_pem(&cert, &key)?;
            let listener = tokio::net::TcpListener::bind(&bind)
                .await
                .map_err(|e| format!("监听 {bind} 失败：{e}"))?;
            let config = omni_transfer::server::ReceiveConfig {
                dest_dir: std::path::PathBuf::from(dest),
                device_name: name,
                trusted_client_fingerprints: trusted_list,
                allow_overwrite,
                confirm: Box::new(|_o| {
                    Some(omni_transfer::server::Decision::Accept { offset: 0 })
                }),
            };
            let (stream, _) = listener
                .accept()
                .await
                .map_err(|e| format!("接受连接失败：{e}"))?;
            let files = omni_transfer::server::accept_session(stream, &identity, &config)
                .await
                .map_err(|e| format!("接收失败：{e}"))?;
            Ok(files
                .into_iter()
                .map(|f| format!("{}|{}|{}", f.file_name, f.size, f.sha256))
                .collect::<Vec<_>>()
                .join("\n"))
        };

        match block_on(fut) {
            Ok(out) => match env.new_string(out) {
                Ok(s) => s.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(e) => {
                set_error(e);
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferSendMulti(addr, serverFp, filePathsJoinedByNewline, deviceName): Int`
///
/// 一次会话发送多个文件（阶段 3）。成功返回 0，失败返回负错误码。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferSendMulti(
    mut env: JNIEnv,
    _this: JObject,
    addr: JString,
    server_fingerprint: JString,
    file_paths: JString,
    device_name: JString,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(addr), Some(fp), Some(paths), Some(name)) = (
            jstring_to_string(&mut env, &addr),
            jstring_to_string(&mut env, &server_fingerprint),
            jstring_to_string(&mut env, &file_paths),
            jstring_to_string(&mut env, &device_name),
        ) else {
            set_error("参数不合法");
            return ERR_INVALID_ARG;
        };
        let files: Vec<std::path::PathBuf> = paths
            .lines()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(std::path::PathBuf::from)
            .collect();
        if files.is_empty() {
            set_error("没有待发送的文件");
            return ERR_INVALID_ARG;
        }

        let fut = async move {
            let identity = omni_transfer::identity::Identity::generate()
                .map_err(|e| format!("生成临时身份失败：{e}"))?;
            omni_transfer::server::send_many(&addr, &fp, &identity, &name, &files)
                .await
                .map_err(|e| format!("发送失败：{e}"))?;
            Ok("ok".to_string())
        };

        match block_on(fut) {
            Ok(_) => 0,
            Err(e) => set_error(e),
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

/// `nativeTransferProgress(): String`
///
/// 返回 `phase|bytes|total|fileIndex|fileCount`（进度轮询用）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferProgress(
    mut env: JNIEnv,
    _this: JObject,
) -> jstring {
    let text = omni_transfer::progress::snapshot().encode();
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// `nativeTransferCancel(): Int`
///
/// 请求取消当前传输（块边界生效）。返回 0。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferCancel(
    _env: JNIEnv,
    _this: JObject,
) -> jint {
    omni_transfer::progress::request_cancel();
    0
}


/// `nativeTransferSendGroup(targets, filePaths, deviceName): String?`
///
/// 群发（阶段 4）：并发向多个目标发送同一批文件。
/// `targets` 格式：每行 `addr=fingerprint`；`filePaths` 每行一个路径。
/// 返回每行 `taskId|status|error|sentFiles`；失败返回 null。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferSendGroup(
    mut env: JNIEnv,
    _this: JObject,
    targets: JString,
    file_paths: JString,
    device_name: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(targets_raw), Some(paths_raw), Some(name)) = (
            jstring_to_string(&mut env, &targets),
            jstring_to_string(&mut env, &file_paths),
            jstring_to_string(&mut env, &device_name),
        ) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };

        let mut parsed = Vec::new();
        for line in targets_raw.lines() {
            let line = line.trim();
            if line.is_empty() {
                continue;
            }
            let Some((addr, fp)) = line.split_once('=') else {
                set_error(format!("目标格式应为 addr=fingerprint：{line}"));
                return std::ptr::null_mut();
            };
            // 空指纹 = 用户在设置里关闭了「核对设备指纹」，跳过钉扎。
            if !fp.is_empty() && fp.len() != 64 {
                set_error("目标指纹长度不合法");
                return std::ptr::null_mut();
            }
            parsed.push(omni_transfer::server::GroupTarget {
                addr: addr.trim().to_string(),
                fingerprint: fp.trim().to_ascii_lowercase(),
            });
        }
        if parsed.is_empty() {
            set_error("没有群发目标");
            return std::ptr::null_mut();
        }

        let files: Vec<std::path::PathBuf> = paths_raw
            .lines()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(std::path::PathBuf::from)
            .collect();
        if files.is_empty() {
            set_error("没有待发送的文件");
            return std::ptr::null_mut();
        }

        let fut = async move {
            let identity = omni_transfer::identity::Identity::generate()
                .map_err(|e| format!("生成会话身份失败：{e}"))?;
            omni_transfer::progress::clear_cancel();
            let results =
                omni_transfer::server::send_group(&parsed, &identity, &name, &files).await;
            Ok(results
                .into_iter()
                .map(|r| format!("{}|{}|{}|{}", r.task_id, r.status, r.error, r.sent_files))
                .collect::<Vec<_>>()
                .join("\n"))
        };

        match block_on(fut) {
            Ok(out) => match env.new_string(out) {
                Ok(v) => v.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(e) => {
                set_error(e);
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferGroupProgress(): String`
///
/// 群发进度快照：每行 `taskId|phase|bytes|total|fileIndex|fileCount|status|error`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferGroupProgress(
    mut env: JNIEnv,
    _this: JObject,
) -> jstring {
    let text = omni_transfer::group::group()
        .snapshot()
        .iter()
        .map(|e| e.encode())
        .collect::<Vec<_>>()
        .join("\n");
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// `nativeSyncScan(dir, maxFiles, maxDepth): String?`
///
/// 扫描目录生成清单（JSON）；失败返回 null。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeSyncScan(
    mut env: JNIEnv,
    _this: JObject,
    dir: JString,
    max_files: jint,
    max_depth: jint,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let Some(dir) = jstring_to_string(&mut env, &dir) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        let max_files = if max_files <= 0 { 2000usize } else { max_files as usize };
        let max_depth = if max_depth <= 0 { 8usize } else { max_depth as usize };

        let fut = async move {
            let manifest = omni_transfer::sync::scan(
                std::path::Path::new(&dir),
                max_files,
                max_depth,
            )
            .await
            .map_err(|e| format!("扫描目录失败：{e}"))?;
            serde_json::to_string(&manifest)
                .map_err(|e| format!("序列化清单失败：{e}"))
        };
        match block_on(fut) {
            Ok(out) => match env.new_string(out) {
                Ok(v) => v.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(e) => {
                set_error(e);
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeSyncDiff(localJson, remoteJson): String?`
///
/// 比较两份清单，返回每行 `kind|path|size|sha256`（kind: added/modified/deleted）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeSyncDiff(
    mut env: JNIEnv,
    _this: JObject,
    local_json: JString,
    remote_json: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(local_raw), Some(remote_raw)) = (
            jstring_to_string(&mut env, &local_json),
            jstring_to_string(&mut env, &remote_json),
        ) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };
        let local: omni_transfer::sync::Manifest = match serde_json::from_str(&local_raw) {
            Ok(v) => v,
            Err(e) => {
                set_error(format!("本地清单解析失败：{e}"));
                return std::ptr::null_mut();
            }
        };
        let remote: omni_transfer::sync::Manifest = match serde_json::from_str(&remote_raw) {
            Ok(v) => v,
            Err(e) => {
                set_error(format!("对端清单解析失败：{e}"));
                return std::ptr::null_mut();
            }
        };
        let out = omni_transfer::sync::diff(&local, &remote)
            .into_iter()
            .map(|c| match &c {
                omni_transfer::sync::Change::Added(e)
                | omni_transfer::sync::Change::Modified(e) => {
                    format!("{}|{}|{}|{}", c.kind(), e.relative_path, e.size, e.sha256)
                }
                omni_transfer::sync::Change::Deleted(p) => {
                    format!("deleted|{p}|0|")
                }
            })
            .collect::<Vec<_>>()
            .join("\n");
        match env.new_string(out) {
            Ok(v) => v.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeSyncApply(addr, serverFp, localRoot, pathsJoinedByNewline, deviceName): Int`
///
/// 把指定相对路径的文件推给对端（只上传，不删除）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeSyncApply(
    mut env: JNIEnv,
    _this: JObject,
    addr: JString,
    server_fingerprint: JString,
    local_root: JString,
    relative_paths: JString,
    device_name: JString,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(addr), Some(fp), Some(root), Some(paths), Some(name)) = (
            jstring_to_string(&mut env, &addr),
            jstring_to_string(&mut env, &server_fingerprint),
            jstring_to_string(&mut env, &local_root),
            jstring_to_string(&mut env, &relative_paths),
            jstring_to_string(&mut env, &device_name),
        ) else {
            set_error("参数不合法");
            return ERR_INVALID_ARG;
        };

        let fut = async move {
            let identity = omni_transfer::identity::Identity::generate()
                .map_err(|e| format!("生成会话身份失败：{e}"))?;
            let root_path = std::path::PathBuf::from(root);
            // 只上传指定路径：逐个重新计算哈希，避免信任 UI 传来的旧清单
            let mut changes = Vec::new();
            for rel in paths.lines().map(str::trim).filter(|s| !s.is_empty()) {
                let local = omni_transfer::sync::safe_join(&root_path, rel)
                    .map_err(|e| format!("路径不安全（{rel}）：{e}"))?;
                let meta = tokio::fs::metadata(&local)
                    .await
                    .map_err(|e| format!("读取失败（{rel}）：{e}"))?;
                let sha = omni_transfer::transfer::sha256_file(&local)
                    .await
                    .map_err(|e| format!("计算哈希失败（{rel}）：{e}"))?;
                changes.push(omni_transfer::sync::Change::Added(
                    omni_transfer::sync::ManifestEntry {
                        relative_path: rel.to_string(),
                        size: meta.len(),
                        sha256: sha,
                        mtime_ms: 0,
                    },
                ));
            }
            if changes.is_empty() {
                return Ok("0".to_string());
            }
            let sent = omni_transfer::server::send_sync(
                &addr,
                &fp,
                &identity,
                &name,
                &root_path,
                &changes,
            )
            .await
            .map_err(|e| format!("同步失败：{e}"))?;
            Ok(sent.to_string())
        };

        match block_on(fut) {
            Ok(_) => 0,
            Err(e) => set_error(e),
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

/// `nativeSyncPreview(addr, serverFp, localRoot, deviceName): String?`
///
/// 一次完成「拉对端清单 → 扫本地 → 算差异」，返回每行 `kind|path|size|sha256`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeSyncPreview(
    mut env: JNIEnv,
    _this: JObject,
    addr: JString,
    server_fingerprint: JString,
    local_root: JString,
    device_name: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let (Some(addr), Some(fp), Some(root), Some(name)) = (
            jstring_to_string(&mut env, &addr),
            jstring_to_string(&mut env, &server_fingerprint),
            jstring_to_string(&mut env, &local_root),
            jstring_to_string(&mut env, &device_name),
        ) else {
            set_error("参数不合法");
            return std::ptr::null_mut();
        };

        let fut = async move {
            let identity = omni_transfer::identity::Identity::generate()
                .map_err(|e| format!("生成会话身份失败：{e}"))?;
            let remote = omni_transfer::server::fetch_manifest(&addr, &fp, &identity, &name)
                .await
                .map_err(|e| format!("拉取对端清单失败：{e}"))?;
            let root_path = std::path::PathBuf::from(root);
            let local = omni_transfer::sync::scan(&root_path, 5000, 12)
                .await
                .map_err(|e| format!("扫描本地目录失败：{e}"))?;
            let changes = omni_transfer::sync::diff(&local, &remote);
            Ok(changes
                .iter()
                .map(|c| match c {
                    omni_transfer::sync::Change::Added(e)
                    | omni_transfer::sync::Change::Modified(e) => {
                        format!("{}|{}|{}|{}", c.kind(), e.relative_path, e.size, e.sha256)
                    }
                    omni_transfer::sync::Change::Deleted(p) => format!("deleted|{p}|0|"),
                })
                .collect::<Vec<_>>()
                .join("\n"))
        };

        match block_on(fut) {
            Ok(out) => match env.new_string(out) {
                Ok(v) => v.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(e) => {
                set_error(e);
                std::ptr::null_mut()
            }
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// `nativeTransferPause(): Int`
///
/// 暂停当前传输（挂起，连接与偏移保留）。返回 0。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferPause(
    _env: JNIEnv,
    _this: JObject,
) -> jint {
    omni_transfer::progress::pause();
    0
}

/// `nativeTransferResume(): Int`
///
/// 继续被暂停的传输。返回 0。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeTransferResume(
    _env: JNIEnv,
    _this: JObject,
) -> jint {
    omni_transfer::progress::resume();
    0
}

/// 从 PEM 还原身份（证书 DER 从 PEM 解出，指纹由 DER 计算）。
fn identity_from_pem(cert_pem: &str, key_pem: &str) -> Result<omni_transfer::identity::Identity, String> {
    let cert_der = pem_block_to_der(cert_pem).ok_or("证书 PEM 解析失败")?;
    let fingerprint = omni_transfer::identity::sha256_hex(&cert_der);
    Ok(omni_transfer::identity::Identity {
        cert_der,
        cert_pem: cert_pem.to_string(),
        key_pem: key_pem.to_string(),
        fingerprint,
    })
}

fn pem_block_to_der(pem: &str) -> Option<Vec<u8>> {
    let mut b64 = String::new();
    for line in pem.lines() {
        let line = line.trim();
        if line.starts_with("-----") || line.is_empty() {
            continue;
        }
        b64.push_str(line);
    }
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = Vec::with_capacity(b64.len() / 4 * 3);
    let mut buf = 0u32;
    let mut bits = 0u32;
    for c in b64.bytes() {
        if c == b'=' {
            break;
        }
        let v = TABLE.iter().position(|&t| t == c)? as u32;
        buf = (buf << 6) | v;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((buf >> bits) as u8);
        }
    }
    Some(out)
}
