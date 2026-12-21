//! 传输控制协议：JSON Lines 帧（每帧一行 JSON）。
//!
//! 为什么用 JSON Lines 而不是二进制 protobuf：
//! - 控制帧很小（每条带 `type`），人类可读便于抓包调试；
//! - 文件数据本体走独立分块二进制帧（见 [`crate::transfer`]），不经过 JSON；
//! - 双方都是 Rust 共享同一套序列化，不存在跨语言格式漂移。
//!
//! ## 帧格式（TLS 之上）
//!
//! - 控制帧：`<JSON>\n`（UTF-8）
//! - 数据块：`CHUNK <index> <length>\n` 后跟 `<length>` 字节原始数据
//!   —— 数据块头是文本行，避免每 1 MiB 都做一次 JSON/base64 编码。

use serde::{Deserialize, Serialize};
use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncWrite, AsyncWriteExt, BufReader};

use crate::{Result, TransferError, PROTOCOL_VERSION};

/// 一条控制消息。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type")]
pub enum Message {
    /// 连接后的第一条消息：协议版本 + 发送方设备标识。
    Hello {
        protocol: u32,
        device_id: String,
        device_name: String,
        #[serde(default)]
        platform: String,
    },
    /// 发送方提出一次传输（文件或目录中的一项）。
    Offer {
        transfer_id: String,
        file_name: String,
        size: u64,
        sha256: String,
        #[serde(default)]
        chunk_size: u32,
        /// 目录同步用：相对路径（`a/b/c.txt`）。普通单文件传输留空。
        ///
        /// 接收端必须经 [`crate::sync::safe_join`] 校验后再落盘，
        /// 绝不允许直接拼接（防目录穿越）。
        #[serde(default)]
        relative_path: String,
    },
    /// 接收方同意接收（可从 offset 续传）。
    Accept { transfer_id: String, offset: u64 },
    /// 接收方拒绝。
    Reject { transfer_id: String, reason: String },
    /// 发送完毕、接收方校验通过。
    Complete { transfer_id: String },
    /// 目录同步：请求对端当前清单。
    ManifestRequest,
    /// 目录同步：对端清单（JSON 序列化的 `Manifest`）。
    Manifest { manifest_json: String },
    /// 出错。
    Error { message: String },
}

impl Message {
    pub fn hello(device_id: &str, device_name: &str, platform: &str) -> Self {
        Message::Hello {
            protocol: PROTOCOL_VERSION,
            device_id: device_id.to_string(),
            device_name: device_name.to_string(),
            platform: platform.to_string(),
        }
    }
}

/// 从流中读一行控制帧（长度上限 64 KiB，防止被恶意对端撑爆）。
pub async fn read_message<R: AsyncRead + Unpin>(reader: &mut BufReader<R>) -> Result<Message> {
    let mut line = String::new();
    let n = reader.read_line(&mut line).await?;
    if n == 0 {
        return Err(TransferError::Protocol("对端关闭了连接".into()));
    }
    if line.len() > 64 * 1024 {
        return Err(TransferError::Protocol("控制帧过大".into()));
    }
    let msg: Message = serde_json::from_str(line.trim_end())?;
    Ok(msg)
}

/// 写一条控制帧（一行 JSON + 换行，并 flush）。
pub async fn write_message<W: AsyncWrite + Unpin>(writer: &mut W, msg: &Message) -> Result<()> {
    let mut line = serde_json::to_string(msg)?;
    line.push('\n');
    writer.write_all(line.as_bytes()).await?;
    writer.flush().await?;
    Ok(())
}

/// 校验对方的 Hello：版本一致 + device_id 非空。
pub fn check_hello(msg: &Message) -> Result<(String, String, String)> {
    match msg {
        Message::Hello { protocol, device_id, device_name, platform } => {
            if *protocol != PROTOCOL_VERSION {
                return Err(TransferError::Protocol(format!(
                    "协议版本不匹配：本端 {PROTOCOL_VERSION}，对端 {protocol}"
                )));
            }
            if device_id.trim().is_empty() {
                return Err(TransferError::Protocol("对端未提供设备标识".into()));
            }
            Ok((device_id.clone(), device_name.clone(), platform.clone()))
        }
        _ => Err(TransferError::Protocol("握手第一条消息必须是 Hello".into())),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn message_roundtrip_json() {
        let m = Message::hello("dev-1", "我的手机", "android");
        let s = serde_json::to_string(&m).unwrap();
        assert!(s.contains("\"type\":\"Hello\""));
        let back: Message = serde_json::from_str(&s).unwrap();
        assert_eq!(m, back);
    }

    #[test]
    fn offer_roundtrip() {
        let m = Message::Offer {
            transfer_id: "t1".into(),
            file_name: "a.bin".into(),
            size: 123,
            sha256: "abc".into(),
            chunk_size: 1024,
            relative_path: String::new(),
        };
        let s = serde_json::to_string(&m).unwrap();
        let back: Message = serde_json::from_str(&s).unwrap();
        assert_eq!(m, back);
    }

    #[test]
    fn check_hello_rejects_wrong_version() {
        let m = Message::Hello {
            protocol: PROTOCOL_VERSION + 1,
            device_id: "x".into(),
            device_name: "y".into(),
            platform: "z".into(),
        };
        assert!(check_hello(&m).is_err());
    }

    #[test]
    fn check_hello_rejects_non_hello() {
        assert!(check_hello(&Message::Error { message: "x".into() }).is_err());
    }

    #[tokio::test]
    async fn write_then_read_message() {
        let mut buf: Vec<u8> = Vec::new();
        write_message(&mut buf, &Message::hello("d", "n", "p")).await.unwrap();
        let mut reader = BufReader::new(&buf[..]);
        let got = read_message(&mut reader).await.unwrap();
        assert_eq!(got, Message::hello("d", "n", "p"));
    }
}
