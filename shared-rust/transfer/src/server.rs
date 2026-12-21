//! 监听服务端与一次完整接收会话。
//!
//! 阶段 1 的「最小可用传输」：
//!
//! ```text
//! 发送方                                     接收方（本模块）
//!   |  TLS 握手（服务端证书指纹必须匹配）   |
//!   | ---- Hello(protocol, device) -------->|
//!   | <--- Hello ----------------------------|
//!   | ---- Offer(id, name, size, sha256) --->|
//!   | <--- Accept(offset) / Reject ----------|  ← 由调用方的确认回调决定
//!   | ---- CHUNK ... (二进制) -------------->|
//!   | ---- Complete -------------------------|
//!   | <--- Complete -------------------------|
//! ```
//!
//! 安全策略（文档 1.2 / 1.3）：
//! - 默认**不自动覆盖**同名文件：目标已存在时拒绝并返回 `Reject`，除非调用方
//!   显式允许覆盖。
//! - 接收前必须经过调用方提供的 `confirm` 回调（UI 用户确认 / 信任设备自动接受）。
//! - 数据先写 `.part`，校验通过才 rename 为最终文件。

use std::net::SocketAddr;
use std::path::{Path, PathBuf};

use tokio::io::{AsyncWriteExt, BufReader};
use tokio::net::{TcpListener, TcpStream};
use tokio_rustls::TlsAcceptor;

use crate::protocol::{check_hello, read_message, write_message, Message};
use crate::tls::{
    client_config_with_identity, ensure_crypto_provider, server_config_with_client_auth,
};
use crate::transfer::receive_file;
use crate::{Result, TransferError};

/// 接收方对一次 `Offer` 的裁决。
#[derive(Debug, Clone, PartialEq)]
pub enum Decision {
    /// 接受；`offset` 为续传起点（0 表示从头）。
    Accept { offset: u64 },
    /// 拒绝，附中文原因。
    Reject(String),
}

/// 接收会话的结果。
#[derive(Debug, Clone)]
pub struct ReceivedFile {
    pub file_name: String,
    pub path: PathBuf,
    pub size: u64,
    pub sha256: String,
    pub from_device_id: String,
    pub from_device_name: String,
}

/// 一次接收会话需要的配置。
pub struct ReceiveConfig {
    /// 允许写入的目录（最终文件写在这里；文件名校验后限制在目录内）。
    pub dest_dir: PathBuf,
    /// 本机对外显示名（Hello 里回给对方看）。
    pub device_name: String,
    /// 已信任客户端指纹（空 = 配对模式：要求出示证书但不比对，由 confirm 决定是否接受）。
    pub trusted_client_fingerprints: Vec<String>,
    /// 是否允许覆盖已存在的同名文件（默认 false）。
    pub allow_overwrite: bool,
    /// 是否允许接收（UI 确认 / 自动接收策略）；返回 None 表示拒绝。
    pub confirm: Box<dyn Fn(&OfferInfo) -> Option<Decision> + Send + Sync>,
}

/// 传给 `confirm` 回调的 Offer 摘要（便于 UI 展示「谁要发什么文件」）。
#[derive(Debug, Clone)]
pub struct OfferInfo {
    pub transfer_id: String,
    pub file_name: String,
    pub size: u64,
    pub sha256: String,
    /// Hello 里自报的标识（不可信，仅供显示）。
    pub device_id: String,
    pub device_name: String,
    /// TLS 客户端证书的 SHA-256 指纹（**密码学可信**）。
    /// confirm 回调应当用它来判断是不是用户确认过的那台设备。
    pub peer_fingerprint: String,
    /// 目录同步用相对路径；普通传输为空串。
    pub relative_path: String,
}

/// 监听一个地址，返回实际绑定的地址（支持 `127.0.0.1:0` 自动选端口）。
pub async fn listen(addr: &str, identity: &crate::identity::Identity) -> Result<(TcpListener, SocketAddr)> {
    ensure_crypto_provider();
    let listener = TcpListener::bind(addr).await?;
    let local = listener.local_addr()?;
    let _ = identity;
    Ok((listener, local))
}

/// 在已绑定的 listener 上接受**一个**连接，完成一次接收会话。
pub async fn accept_one(
    listener: &TcpListener,
    identity: &crate::identity::Identity,
    config: &ReceiveConfig,
) -> Result<ReceivedFile> {
    let (stream, _peer) = listener.accept().await?;
    crate::progress::begin(1);
    let out = accept_stream(stream, identity, config).await;
    crate::progress::set_phase(match &out {
        Ok(_) => crate::progress::Phase::Done,
        Err(_) if crate::progress::is_cancelled() => crate::progress::Phase::Cancelled,
        Err(_) => crate::progress::Phase::Failed,
    });
    out
}

/// 在一个已建立的 TCP 连接上完成一次接收会话（TLS 服务端）。
pub async fn accept_stream(
    stream: TcpStream,
    identity: &crate::identity::Identity,
    config: &ReceiveConfig,
) -> Result<ReceivedFile> {
    // 双向核验：服务端强制要求客户端证书；已配对模式下只放行信任列表内的指纹。
    let acceptor = TlsAcceptor::from(server_config_with_client_auth(
        identity,
        &config.trusted_client_fingerprints,
    )?);
    let tls = acceptor
        .accept(stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    // 从握手结果里取客户端证书指纹：这是**密码学证明过**的身份，不是对方自报的。
    let peer_fingerprint = tls
        .get_ref()
        .1
        .peer_certificates()
        .and_then(|certs| certs.first())
        .map(|c| crate::identity::sha256_hex(c.as_ref()))
        .ok_or_else(|| TransferError::Tls("对端未出示客户端证书".into()))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);

    // ---- Hello 握手 ----
    let their_hello = read_message(&mut reader).await?;
    let (device_id, device_name, _platform) = check_hello(&their_hello)?;
    // 回显本机身份：device_id 用证书指纹（与配对时交换的标识一致）。
    // 不能传空串 —— 对端同样会跑 check_hello 校验，空 id 会被判为非法握手。
    write_message(
        &mut wr,
        &Message::hello(identity.fingerprint(), &config.device_name, "receiver"),
    )
    .await?;

    // Hello 里自报的 device_id 只能作为「显示名」参考；
    // 真正可信的身份是 TLS 客户端证书指纹（peer_fingerprint）。
    let _ = &device_id;

    // ---- Offer ----
    let offer = match read_message(&mut reader).await? {
        Message::Offer { transfer_id, file_name, size, sha256, chunk_size: _, relative_path } => OfferInfo {
            transfer_id,
            file_name,
            size,
            sha256,
            device_id: device_id.clone(),
            device_name: device_name.clone(),
            peer_fingerprint: peer_fingerprint.clone(),
            relative_path,
        },
        other => {
            let msg = format!("期望 Offer，收到 {other:?}");
            let _ = write_message(&mut wr, &Message::Error { message: msg.clone() }).await;
            return Err(TransferError::Protocol(msg));
        }
    };

    // 文件名安全校验：不允许路径分隔符、..、空名
    let safe_name = sanitize_file_name(&offer.file_name)
        .ok_or_else(|| TransferError::Protocol(format!("非法文件名：{}", offer.file_name)))?;

    // ---- 确认策略 ----
    let decision = (config.confirm)(&offer).unwrap_or_else(|| Decision::Reject("接收方未确认".into()));
    let dest = config.dest_dir.join(&safe_name);
    let mut decision = decision;
    if let Decision::Accept { .. } = decision {
        if dest.exists() && !config.allow_overwrite {
            decision = Decision::Reject("目标目录已存在同名文件，且未开启自动覆盖".into());
        }
    }

    match decision {
        Decision::Reject(reason) => {
            let _ = write_message(
                &mut wr,
                &Message::Reject { transfer_id: offer.transfer_id.clone(), reason: reason.clone() },
            )
            .await;
            return Err(TransferError::Rejected(reason));
        }
        Decision::Accept { offset } => {
            write_message(
                &mut wr,
                &Message::Accept { transfer_id: offer.transfer_id.clone(), offset },
            )
            .await?;
            tokio::fs::create_dir_all(&config.dest_dir).await?;
            crate::progress::set_file(0, offer.size);
            let n = receive_file(&mut reader, &dest, offset, offer.size, &offer.sha256).await?;
            write_message(
                &mut wr,
                &Message::Complete { transfer_id: offer.transfer_id.clone() },
            )
            .await?;
            wr.flush().await?;
            Ok(ReceivedFile {
                file_name: safe_name,
                path: dest,
                size: n,
                sha256: offer.sha256,
                from_device_id: device_id,
                from_device_name: device_name,
            })
        }
    }
}

/// 在一个连接上接收**多个**文件（阶段 3）。
///
/// 协议：对端连续发 `Offer`，本端逐个 `Accept`/`Reject` 并接收数据；
/// 对端发完最后一个文件后关闭连接。
///
/// 每个文件都独立走 `.part` → 校验 → rename，任何一个失败都不影响已完成的文件。
pub async fn accept_session(
    stream: TcpStream,
    identity: &crate::identity::Identity,
    config: &ReceiveConfig,
) -> Result<Vec<ReceivedFile>> {
    let acceptor = TlsAcceptor::from(server_config_with_client_auth(
        identity,
        &config.trusted_client_fingerprints,
    )?);
    let tls = acceptor
        .accept(stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    let peer_fingerprint = tls
        .get_ref()
        .1
        .peer_certificates()
        .and_then(|certs| certs.first())
        .map(|c| crate::identity::sha256_hex(c.as_ref()))
        .ok_or_else(|| TransferError::Tls("对端未出示客户端证书".into()))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);

    let their_hello = read_message(&mut reader).await?;
    let (device_id, device_name, _platform) = check_hello(&their_hello)?;
    let _ = &device_id;
    write_message(
        &mut wr,
        &Message::hello(identity.fingerprint(), &config.device_name, "receiver"),
    )
    .await?;

    crate::progress::begin(0);
    let mut received = Vec::new();
    loop {
        if crate::progress::is_cancelled() {
            break;
        }
        let offer = match read_message(&mut reader).await {
            Ok(Message::Offer { transfer_id, file_name, size, sha256, chunk_size: _, relative_path }) => {
                OfferInfo {
                    transfer_id,
                    file_name,
                    size,
                    sha256,
                    device_id: device_id.clone(),
                    device_name: device_name.clone(),
                    peer_fingerprint: peer_fingerprint.clone(),
                relative_path,
                }
            }
            // 目录同步：扫描本端目录并回清单（只读，不写盘）
            Ok(Message::ManifestRequest) => {
                let manifest = crate::sync::scan(&config.dest_dir, 5000, 12)
                    .await
                    .unwrap_or_default();
                let json = serde_json::to_string(&manifest)
                    .unwrap_or_else(|_| "{\"entries\":[]}".to_string());
                let _ = write_message(&mut wr, &Message::Manifest { manifest_json: json }).await;
                continue;
            }
            Ok(Message::Error { .. }) => break,
            Ok(_) => continue,
            Err(_) => break,
        };

        // 目录同步会带相对路径：必须经 safe_join 校验（拒绝 .. / 绝对路径 / 盘符）
        let (safe_name, dest) = if offer.relative_path.is_empty() {
            match sanitize_file_name(&offer.file_name) {
                Some(n) => (n.clone(), config.dest_dir.join(&n)),
                None => {
                    let _ = write_message(
                        &mut wr,
                        &Message::Reject {
                            transfer_id: offer.transfer_id.clone(),
                            reason: "文件名不合法".into(),
                        },
                    )
                    .await;
                    continue;
                }
            }
        } else {
            match crate::sync::safe_join(&config.dest_dir, &offer.relative_path) {
                Ok(p) => (offer.relative_path.clone(), p),
                Err(e) => {
                    let _ = write_message(
                        &mut wr,
                        &Message::Reject {
                            transfer_id: offer.transfer_id.clone(),
                            reason: format!("相对路径不安全：{e}"),
                        },
                    )
                    .await;
                    continue;
                }
            }
        };
        let mut decision = (config.confirm)(&offer)
            .unwrap_or_else(|| Decision::Reject("接收方未确认".into()));
        if let Decision::Accept { .. } = decision {
            if dest.exists() && !config.allow_overwrite {
                decision = Decision::Reject("目标目录已存在同名文件，且未开启自动覆盖".into());
            }
        }
        match decision {
            Decision::Reject(reason) => {
                let _ = write_message(
                    &mut wr,
                    &Message::Reject { transfer_id: offer.transfer_id.clone(), reason },
                )
                .await;
            }
            Decision::Accept { offset } => {
                write_message(
                    &mut wr,
                    &Message::Accept { transfer_id: offer.transfer_id.clone(), offset },
                )
                .await?;
                // 目录同步会写子目录：必须建到 dest 的父目录，只建根目录不够
                let parent = dest.parent().unwrap_or(&config.dest_dir);
                tokio::fs::create_dir_all(parent).await?;
                let n = receive_file(&mut reader, &dest, offset, offer.size, &offer.sha256).await?;
                write_message(
                    &mut wr,
                    &Message::Complete { transfer_id: offer.transfer_id.clone() },
                )
                .await?;
                wr.flush().await?;
                received.push(ReceivedFile {
                    file_name: safe_name,
                    path: dest,
                    size: n,
                    sha256: offer.sha256,
                    from_device_id: device_id.clone(),
                    from_device_name: device_name.clone(),
                });
            }
        }
    }
    crate::progress::set_phase(if crate::progress::is_cancelled() {
        crate::progress::Phase::Cancelled
    } else {
        crate::progress::Phase::Done
    });
    Ok(received)
}

/// 发送方：在一个连接上依次发送多个文件（阶段 3）。
pub async fn send_many(
    addr: &str,
    expected_server_fingerprint: &str,
    identity: &crate::identity::Identity,
    device_name: &str,
    files: &[std::path::PathBuf],
) -> Result<usize> {
    ensure_crypto_provider();
    let stream = TcpStream::connect(addr).await?;
    let connector = tokio_rustls::TlsConnector::from(client_config_with_identity(
        expected_server_fingerprint,
        Some(identity),
    )?);
    let server_name = rustls::pki_types::ServerName::try_from("omni-device")
        .map_err(|e| TransferError::Tls(format!("server name: {e}")))?
        .to_owned();
    let tls = connector
        .connect(server_name, stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);

    write_message(&mut wr, &Message::hello(identity.fingerprint(), device_name, "sender")).await?;
    let their = read_message(&mut reader).await?;
    check_hello(&their)?;

    crate::progress::begin(files.len() as u64);
    let mut sent = 0usize;
    for (i, path) in files.iter().enumerate() {
        if crate::progress::is_cancelled() {
            break;
        }
        let offer = crate::transfer::build_offer(path, &format!("t-{i}")).await?;
        let (size, chunk_size) = match &offer {
            Message::Offer { size, chunk_size, .. } => (*size, *chunk_size),
            _ => unreachable!(),
        };
        crate::progress::set_file(i as u64, size);
        write_message(&mut wr, &offer).await?;
        match read_message(&mut reader).await? {
            Message::Accept { offset, .. } => {
                crate::transfer::send_file(&mut wr, path, offset, chunk_size).await?;
                write_message(&mut wr, &Message::Complete { transfer_id: format!("t-{i}") }).await?;
                wr.flush().await?;
                // 接收端会回一个 Complete 作为确认，读掉它
                let _ = read_message(&mut reader).await;
                sent += 1;
            }
            // 单个文件被拒不应中断整个会话（继续发下一个）
            Message::Reject { .. } => continue,
            other => {
                return Err(TransferError::Protocol(format!("期望 Accept/Reject，收到 {other:?}")))
            }
        }
    }
    crate::progress::set_phase(if crate::progress::is_cancelled() {
        crate::progress::Phase::Cancelled
    } else {
        crate::progress::Phase::Done
    });
    Ok(sent)
}

/// 一个群发目标。
#[derive(Debug, Clone, PartialEq)]
pub struct GroupTarget {
    /// 目标地址 `host:port`（同时作为进度表的 task_id）。
    pub addr: String,
    /// 目标证书指纹（必须由调用方确认过，不能来自 mDNS 声称值）。
    pub fingerprint: String,
}

/// 群发结果。
#[derive(Debug, Clone, PartialEq)]
pub struct GroupResult {
    pub task_id: String,
    /// `done` / `failed` / `cancelled`
    pub status: String,
    pub error: String,
    /// 成功发送的文件数。
    pub sent_files: usize,
}

/// 并发向多个目标发送同一批文件（阶段 4 局域网群发）。
///
/// ## 并发模型
///
/// 每个目标一条独立 TLS 连接、独立会话、独立进度槽（[`crate::group`]），
/// 互不阻塞：某个设备拒绝或超时不会拖慢其他设备。
///
/// ## 身份要求（文档 18.6）
///
/// 每个 [GroupTarget] 都必须带指纹 —— 调用方（UI）必须让用户逐设备确认，
/// 不允许把 mDNS 广播里的指纹直接当成信任依据。
pub async fn send_group(
    targets: &[GroupTarget],
    identity: &crate::identity::Identity,
    device_name: &str,
    files: &[std::path::PathBuf],
) -> Vec<GroupResult> {
    ensure_crypto_provider();
    let reg = crate::group::group();
    reg.begin(targets.iter().map(|t| t.addr.clone()).collect::<Vec<_>>());

    let mut handles = Vec::with_capacity(targets.len());
    for target in targets {
        let addr = target.addr.clone();
        let fp = target.fingerprint.clone();
        // 每个目标独立生成一个会话身份：避免共享同一私钥对象带来的跨任务耦合
        let session_identity = match crate::identity::Identity::generate() {
            Ok(id) => id,
            Err(e) => {
                reg.finish(&addr, "failed", &format!("生成会话身份失败：{e}"));
                handles.push(None);
                continue;
            }
        };
        let files = files.to_vec();
        let name = device_name.to_string();
        let _ = identity;
        let task_addr = addr.clone();
        let task = tokio::spawn(async move {
            send_group_one(&task_addr, &fp, &session_identity, &name, &files).await
        });
        handles.push(Some((addr, task)));
    }

    let mut out = Vec::new();
    for item in handles.into_iter().flatten() {
        let (addr, task) = item;
        match task.await {
            Ok(Ok(sent)) => {
                reg.finish(&addr, "done", "");
                out.push(GroupResult {
                    task_id: addr,
                    status: "done".into(),
                    error: String::new(),
                    sent_files: sent,
                });
            }
            Ok(Err(e)) => {
                let msg = e.to_string();
                reg.finish(&addr, "failed", &msg);
                out.push(GroupResult {
                    task_id: addr,
                    status: "failed".into(),
                    error: msg,
                    sent_files: 0,
                });
            }
            Err(join_err) => {
                let msg = format!("任务异常终止：{join_err}");
                reg.finish(&addr, "failed", &msg);
                out.push(GroupResult {
                    task_id: addr,
                    status: "failed".into(),
                    error: msg,
                    sent_files: 0,
                });
            }
        }
    }
    out
}

/// 单个目标的发送实现（进度写入按任务的槽位）。
async fn send_group_one(
    addr: &str,
    expected_fingerprint: &str,
    identity: &crate::identity::Identity,
    device_name: &str,
    files: &[std::path::PathBuf],
) -> Result<usize> {
    let stream = TcpStream::connect(addr).await?;
    let connector = tokio_rustls::TlsConnector::from(client_config_with_identity(
        expected_fingerprint,
        Some(identity),
    )?);
    let server_name = rustls::pki_types::ServerName::try_from("omni-device")
        .map_err(|e| TransferError::Tls(format!("server name: {e}")))?
        .to_owned();
    let tls = connector
        .connect(server_name, stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);
    write_message(&mut wr, &Message::hello(identity.fingerprint(), device_name, "sender")).await?;
    check_hello(&read_message(&mut reader).await?)?;

    let reg = crate::group::group();
    reg.update(addr, |e| {
        e.progress.total = files.len() as u64;
        e.progress.phase = crate::progress::Phase::Transferring;
    });

    let mut sent = 0usize;
    for (i, path) in files.iter().enumerate() {
        if crate::progress::is_cancelled() {
            return Ok(sent);
        }
        let offer = crate::transfer::build_offer(path, &format!("t-{i}")).await?;
        let (size, chunk_size) = match &offer {
            Message::Offer { size, chunk_size, .. } => (*size, *chunk_size),
            _ => unreachable!(),
        };
        reg.update(addr, |e| {
            e.progress.file_index = i as u64;
            e.progress.total = size;
            e.progress.bytes = 0;
        });
        write_message(&mut wr, &offer).await?;
        match read_message(&mut reader).await? {
            Message::Accept { offset, .. } => {
                let task = addr.to_string();
                crate::transfer::send_file_with(
                    &mut wr,
                    path,
                    offset,
                    chunk_size,
                    |n| crate::group::group().add_bytes(&task, n),
                )
                .await?;
                write_message(&mut wr, &Message::Complete { transfer_id: format!("t-{i}") }).await?;
                wr.flush().await?;
                let _ = read_message(&mut reader).await;
                sent += 1;
            }
            Message::Reject { .. } => continue,
            other => {
                return Err(TransferError::Protocol(format!("期望 Accept/Reject，收到 {other:?}")))
            }
        }
    }
    Ok(sent)
}

/// 目录增量同步：把 `changes` 里需要上传的文件按**相对路径**推给对端。
///
/// - 只处理 `Added` / `Modified`（`Deleted` 由上层决定，默认不执行）
/// - 每个文件带 `relative_path`，接收端用 `safe_join` 校验后建目录落盘
///
/// 返回成功发送的文件数。
pub async fn send_sync(
    addr: &str,
    expected_server_fingerprint: &str,
    identity: &crate::identity::Identity,
    device_name: &str,
    local_root: &std::path::Path,
    changes: &[crate::sync::Change],
) -> Result<usize> {
    ensure_crypto_provider();
    let stream = TcpStream::connect(addr).await?;
    let connector = tokio_rustls::TlsConnector::from(client_config_with_identity(
        expected_server_fingerprint,
        Some(identity),
    )?);
    let server_name = rustls::pki_types::ServerName::try_from("omni-device")
        .map_err(|e| TransferError::Tls(format!("server name: {e}")))?
        .to_owned();
    let tls = connector
        .connect(server_name, stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);
    write_message(&mut wr, &Message::hello(identity.fingerprint(), device_name, "sender")).await?;
    check_hello(&read_message(&mut reader).await?)?;

    let uploads: Vec<&crate::sync::ManifestEntry> = changes
        .iter()
        .filter_map(|c| match c {
            crate::sync::Change::Added(e) | crate::sync::Change::Modified(e) => Some(e),
            crate::sync::Change::Deleted(_) => None,
        })
        .collect();

    crate::progress::begin(uploads.len() as u64);
    let mut sent = 0usize;
    for (i, entry) in uploads.iter().enumerate() {
        if crate::progress::is_cancelled() {
            break;
        }
        let path = crate::sync::safe_join(local_root, &entry.relative_path)?;
        let offer = crate::transfer::build_offer_with_path(
            &path,
            &format!("s-{i}"),
            &entry.relative_path,
        )
        .await?;
        let chunk_size = match &offer {
            Message::Offer { chunk_size, .. } => *chunk_size,
            _ => crate::DEFAULT_CHUNK_SIZE,
        };
        crate::progress::set_file(i as u64, entry.size);
        write_message(&mut wr, &offer).await?;
        match read_message(&mut reader).await? {
            Message::Accept { offset, .. } => {
                crate::transfer::send_file(&mut wr, &path, offset, chunk_size).await?;
                write_message(&mut wr, &Message::Complete { transfer_id: format!("s-{i}") }).await?;
                wr.flush().await?;
                let _ = read_message(&mut reader).await;
                sent += 1;
            }
            Message::Reject { .. } => continue,
            other => {
                return Err(TransferError::Protocol(format!("期望 Accept/Reject，收到 {other:?}")))
            }
        }
    }
    crate::progress::set_phase(crate::progress::Phase::Done);
    Ok(sent)
}

/// 目录同步：连到对端拉取它的目录清单（只读握手，不传文件）。
pub async fn fetch_manifest(
    addr: &str,
    expected_server_fingerprint: &str,
    identity: &crate::identity::Identity,
    device_name: &str,
) -> Result<crate::sync::Manifest> {
    ensure_crypto_provider();
    let stream = TcpStream::connect(addr).await?;
    let connector = tokio_rustls::TlsConnector::from(client_config_with_identity(
        expected_server_fingerprint,
        Some(identity),
    )?);
    let server_name = rustls::pki_types::ServerName::try_from("omni-device")
        .map_err(|e| TransferError::Tls(format!("server name: {e}")))?
        .to_owned();
    let tls = connector
        .connect(server_name, stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);
    write_message(&mut wr, &Message::hello(identity.fingerprint(), device_name, "sender")).await?;
    check_hello(&read_message(&mut reader).await?)?;
    write_message(&mut wr, &Message::ManifestRequest).await?;
    match read_message(&mut reader).await? {
        Message::Manifest { manifest_json } => serde_json::from_str(&manifest_json)
            .map_err(|e| TransferError::Protocol(format!("对端清单解析失败：{e}"))),
        other => Err(TransferError::Protocol(format!("期望 Manifest，收到 {other:?}"))),
    }
}

/// 过滤掉路径分隔符与 `..`，只保留一个纯文件名；不合法返回 None。
pub fn sanitize_file_name(name: &str) -> Option<String> {
    let trimmed = name.trim();
    if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
        return None;
    }
    if trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\0') {
        return None;
    }
    Some(trimmed.to_string())
}

/// 发送方：连到 `addr`，按指纹钉扎校验服务端证书，然后发一个文件。
///
/// `confirm` 不在发送方：接收方会回 Accept / Reject。
pub async fn send_one(
    addr: &str,
    expected_server_fingerprint: &str,
    identity: &crate::identity::Identity,
    device_name: &str,
    path: &Path,
) -> Result<()> {
    ensure_crypto_provider();
    let stream = TcpStream::connect(addr).await?;
    let connector = tokio_rustls::TlsConnector::from(client_config_with_identity(
        expected_server_fingerprint,
        Some(identity),
    )?);
    let server_name = rustls::pki_types::ServerName::try_from("omni-device")
        .map_err(|e| TransferError::Tls(format!("server name: {e}")))?
        .to_owned();
    let tls = connector
        .connect(server_name, stream)
        .await
        .map_err(|e| TransferError::Tls(format!("TLS 握手失败：{e}")))?;

    let (rd, mut wr) = tokio::io::split(tls);
    let mut reader = BufReader::new(rd);

    crate::progress::begin(1);

    // Hello 往返
    write_message(&mut wr, &Message::hello(identity.fingerprint(), device_name, "sender")).await?;
    let their = read_message(&mut reader).await?;
    check_hello(&their)?;

    // Offer
    let offer = crate::transfer::build_offer(path, "t-1").await?;
    let (size, sha, chunk_size) = match &offer {
        Message::Offer { size, sha256, chunk_size, .. } => (*size, sha256.clone(), *chunk_size),
        _ => unreachable!(),
    };
    write_message(&mut wr, &offer).await?;

    // 等 Accept / Reject
    crate::progress::set_file(0, size);
    match read_message(&mut reader).await? {
        Message::Accept { offset, .. } => {
            crate::transfer::send_file(&mut wr, path, offset, chunk_size).await?;
            write_message(&mut wr, &Message::Complete { transfer_id: "t-1".into() }).await?;
            wr.flush().await?;
            let _ = (size, sha);
            crate::progress::set_phase(crate::progress::Phase::Done);
            Ok(())
        }
        Message::Reject { reason, .. } => Err(TransferError::Rejected(reason)),
        other => Err(TransferError::Protocol(format!("期望 Accept/Reject，收到 {other:?}"))),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitize_rejects_traversal() {
        assert_eq!(sanitize_file_name("a.txt").as_deref(), Some("a.txt"));
        assert!(sanitize_file_name("../a.txt").is_none());
        assert!(sanitize_file_name("dir/a.txt").is_none());
        assert!(sanitize_file_name("dir\\a.txt").is_none());
        assert!(sanitize_file_name("..").is_none());
        assert!(sanitize_file_name("  ").is_none());
    }
}
