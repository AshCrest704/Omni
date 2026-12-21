//! Omni 文件传输共享核心（Android 与 Windows 共用）。
//!
//! 本 crate 不绑定任何 UI / 平台 API，只提供可测试的协议与算法层：
//!
//! - [`protocol`]：JSON Lines 控制帧（`Hello` / `Offer` / `Accept` / `Reject` /
//!   `Chunk` / `Complete` / `Error`）与版本协商。
//! - [`identity`]：自签证书身份（`rcgen`）—— 证书 PEM、私钥 PEM、SHA-256 指纹。
//! - [`tls`]：rustls 服务端 / 客户端配置；客户端**按固定指纹**校验服务端证书，
//!   绝不「接受任意证书」。
//! - [`transfer`]：基于 TLS 流的分块发送 / 接收、SHA-256 校验、断点续传偏移。
//! - [`server`]：监听 + 一次完整会话（Offer → Accept/Reject → Chunk → Complete）。
//!
//! 阶段目标：先打通 Android ↔ Windows 最小可用双向传输（LAN TCP + TLS 1.3 +
//! 用户确认 + SHA-256 校验），后续阶段再叠加发现、二维码、ICE/P2P、中继、同步等。

pub mod discovery;
pub mod group;
pub mod identity;
pub mod pairing;
pub mod progress;
pub mod protocol;
pub mod server;
pub mod sync;
pub mod tls;
pub mod transfer;

/// 协议版本。Hello 里携带；不匹配时拒绝并给出明确原因。
pub const PROTOCOL_VERSION: u32 = 1;

/// 默认分块大小：1 MiB（文档 13.4：默认 1 MiB，可协商）。
pub const DEFAULT_CHUNK_SIZE: u32 = 1024 * 1024;

/// 统一错误类型（含可读中文消息；不泄漏私钥/令牌）。
#[derive(Debug, thiserror::Error)]
pub enum TransferError {
    #[error("IO 错误：{0}")]
    Io(#[from] std::io::Error),
    #[error("协议错误：{0}")]
    Protocol(String),
    #[error("TLS 错误：{0}")]
    Tls(String),
    #[error("身份错误：{0}")]
    Identity(String),
    #[error("校验失败：{0}")]
    Checksum(String),
    #[error("被对方拒绝：{0}")]
    Rejected(String),
    #[error("序列化错误：{0}")]
    Json(#[from] serde_json::Error),
}

pub type Result<T> = std::result::Result<T, TransferError>;
