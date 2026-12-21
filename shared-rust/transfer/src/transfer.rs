//! 分块传输：在 TLS 流上发送 / 接收一个文件，带 SHA-256 校验与续传偏移。
//!
//! ## 数据帧格式（TLS 之上，接在 Offer/Accept 控制帧之后）
//!
//! 每个数据块：
//! ```text
//! CHUNK <index> <length>\n
//! <length 字节原始数据>
//! ```
//! 块头是文本行，数据体是原始字节（不走 base64/JSON，避免 33% 膨胀与拷贝）。
//!
//! 发送结束后写一个控制帧 `Complete`；接收方边收边算 SHA-256，
//! 收完比对 `Offer.sha256`，不一致就报 `Checksum` 错误并**不**把临时文件改名为成品。
//!
//! ## 续传
//!
//! `Accept { offset }` 告诉发送方从哪个偏移开始。发送方 seek 到 offset 再发。
//! 接收方把数据追加到 `.part` 临时文件，收完校验通过才原子 rename 为最终文件。

use std::path::{Path, PathBuf};

use sha2::{Digest, Sha256};
use tokio::fs::{File, OpenOptions};
use tokio::io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt, BufReader};

use crate::progress::{self, Phase};
use crate::protocol::Message;
use crate::{Result, TransferError, DEFAULT_CHUNK_SIZE};

/// 发送一个文件的数据块（从 `offset` 开始），末尾写 `Complete`。
///
/// 调用前提：已经发出 `Offer` 并收到 `Accept { offset }`。
pub async fn send_file<W: tokio::io::AsyncWrite + Unpin>(
    writer: &mut W,
    path: &Path,
    offset: u64,
    chunk_size: u32,
) -> Result<u64> {
    send_file_with(writer, path, offset, chunk_size, |n| progress::add_bytes(n)).await
}

/// 同 [send_file]，但把「已传字节」交给调用方（群发时写入按任务隔离的进度表）。
pub async fn send_file_with<W, F>(
    writer: &mut W,
    path: &Path,
    offset: u64,
    chunk_size: u32,
    mut on_bytes: F,
) -> Result<u64>
where
    W: tokio::io::AsyncWrite + Unpin,
    F: FnMut(u64),
{
    let chunk = if chunk_size == 0 { DEFAULT_CHUNK_SIZE } else { chunk_size } as usize;
    let mut file = File::open(path).await?;
    let total = file.metadata().await?.len();
    if offset > total {
        return Err(TransferError::Protocol(format!(
            "续传偏移 {offset} 超过文件大小 {total}"
        )));
    }
    file.seek(std::io::SeekFrom::Start(offset)).await?;

    let mut buf = vec![0u8; chunk];
    let mut sent = 0u64;
    let mut index = 0u64;
    progress::set_phase(Phase::Transferring);
    loop {
        // 取消检查放在块边界：不会切断半块导致对端拿到不完整数据
        if progress::is_cancelled() {
            return Err(TransferError::Rejected("已取消".into()));
        }
        // 暂停是挂起（连接与偏移都保留），恢复后从块边界继续
        if !progress::wait_if_paused().await {
            return Err(TransferError::Rejected("已取消".into()));
        }
        let n = file.read(&mut buf).await?;
        if n == 0 {
            break;
        }
        let header = format!("CHUNK {index} {n}\n");
        writer.write_all(header.as_bytes()).await?;
        writer.write_all(&buf[..n]).await?;
        sent += n as u64;
        on_bytes(n as u64);
        index += 1;
    }
    writer.flush().await?;
    Ok(sent)
}

/// 接收方：读取一个数据块头，返回 `(index, length)`；遇到控制帧（`{` 开头）返回 None。
///
/// 这里用 `BufReader` 读，块头行与后续字节都在同一个缓冲里，不会丢数据。
pub async fn read_chunk_header<R: tokio::io::AsyncRead + Unpin>(
    reader: &mut BufReader<R>,
) -> Result<Option<(u64, usize)>> {
    use tokio::io::AsyncBufReadExt;
    let mut line = String::new();
    let n = reader.read_line(&mut line).await?;
    if n == 0 {
        return Ok(None);
    }
    let line = line.trim_end();
    if let Some(rest) = line.strip_prefix("CHUNK ") {
        let mut parts = rest.split_whitespace();
        let idx: u64 = parts
            .next()
            .and_then(|s| s.parse().ok())
            .ok_or_else(|| TransferError::Protocol("块头 index 非法".into()))?;
        let len: usize = parts
            .next()
            .and_then(|s| s.parse().ok())
            .ok_or_else(|| TransferError::Protocol("块头 length 非法".into()))?;
        if len > 8 * 1024 * 1024 {
            return Err(TransferError::Protocol(format!("块过大：{len} 字节")));
        }
        return Ok(Some((idx, len)));
    }
    // 不是 CHUNK：把这一行放回去很麻烦；调用方按控制帧处理时应该先看首字符。
    // 这里约定：数据接收循环只读 CHUNK 行；控制帧由调用方另读。
    Err(TransferError::Protocol(format!("期望 CHUNK 头，收到：{line}")))
}

/// 接收一个文件到 `dest`，返回写入的总字节数。
///
/// - `offset`：从该偏移续传（临时文件已存在且长度 == offset 时追加）。
/// - `expected_size` / `expected_sha256`：来自 Offer，用于校验。
///
/// 校验通过后才把 `.part` 改名为 `dest`；校验失败返回 [`TransferError::Checksum`]
/// 且不产出成品文件。
pub async fn receive_file<R: tokio::io::AsyncRead + Unpin>(
    reader: &mut BufReader<R>,
    dest: &Path,
    offset: u64,
    expected_size: u64,
    expected_sha256: &str,
) -> Result<u64> {
    let part = part_path(dest);
    let mut out = OpenOptions::new()
        .create(true)
        .write(true)
        .read(true)
        .open(&part)
        .await?;
    let existing = out.metadata().await?.len();
    if existing != offset {
        return Err(TransferError::Protocol(format!(
            "续传偏移不一致：临时文件 {existing} 字节，Accept.offset={offset}"
        )));
    }
    out.seek(std::io::SeekFrom::Start(offset)).await?;

    // 续传时先对已有部分做哈希
    let mut hasher = Sha256::new();
    if offset > 0 {
        let mut existing_file = File::open(&part).await?;
        let mut buf = vec![0u8; 64 * 1024];
        let mut remaining = offset;
        while remaining > 0 {
            let want = remaining.min(buf.len() as u64) as usize;
            let n = existing_file.read(&mut buf[..want]).await?;
            if n == 0 {
                break;
            }
            hasher.update(&buf[..n]);
            remaining -= n as u64;
        }
    }

    let mut written = offset;
    let mut buf = vec![0u8; 64 * 1024];
    progress::set_phase(Phase::Transferring);
    loop {
        if progress::is_cancelled() {
            return Err(TransferError::Rejected("已取消".into()));
        }
        // 暂停是挂起（连接与偏移都保留），恢复后从块边界继续
        if !progress::wait_if_paused().await {
            return Err(TransferError::Rejected("已取消".into()));
        }
        match read_chunk_header(reader).await? {
            Some((_idx, len)) => {
                let mut left = len;
                while left > 0 {
                    let want = left.min(buf.len());
                    let n = reader.read(&mut buf[..want]).await?;
                    if n == 0 {
                        return Err(TransferError::Protocol("数据块提前结束".into()));
                    }
                    hasher.update(&buf[..n]);
                    out.write_all(&buf[..n]).await?;
                    written += n as u64;
                    progress::add_bytes(n as u64);
                    left -= n;
                }
            }
            None => break,
        }
        // 如果已经收满 expected_size，后面应是一条控制帧；交给调用方读。
        if expected_size > 0 && written >= expected_size {
            break;
        }
    }
    out.flush().await?;
    out.sync_all().await?;
    drop(out);

    progress::set_phase(Phase::Verifying);
    let actual = hex::encode(hasher.finalize());
    if !expected_sha256.is_empty() && actual != expected_sha256.to_ascii_lowercase() {
        return Err(TransferError::Checksum(format!(
            "SHA-256 不一致：期望 {expected_sha256}，实际 {actual}"
        )));
    }
    if expected_size > 0 && written != expected_size {
        return Err(TransferError::Checksum(format!(
            "大小不一致：期望 {expected_size}，实际 {written}"
        )));
    }
    tokio::fs::rename(&part, dest).await?;
    Ok(written)
}

/// 临时文件路径：`<dest>.part`。
pub fn part_path(dest: &Path) -> PathBuf {
    let mut s = dest.as_os_str().to_os_string();
    s.push(".part");
    PathBuf::from(s)
}

/// 计算文件 SHA-256（流式，64 KiB 块）。
pub async fn sha256_file(path: &Path) -> Result<String> {
    let mut f = File::open(path).await?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = f.read(&mut buf).await?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

/// 发送方在读 `Accept` 之前需要先发 `Offer`；这个小工具把 Offer 的字段算出来。
pub async fn build_offer(path: &Path, transfer_id: &str) -> Result<Message> {
    build_offer_with_path(path, transfer_id, "").await
}

/// 同 [build_offer]，但可带相对路径（目录同步用）。
pub async fn build_offer_with_path(
    path: &Path,
    transfer_id: &str,
    relative_path: &str,
) -> Result<Message> {
    let meta = tokio::fs::metadata(path).await?;
    let sha = sha256_file(path).await?;
    Ok(Message::Offer {
        transfer_id: transfer_id.to_string(),
        file_name: path
            .file_name()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_else(|| "file".into()),
        size: meta.len(),
        sha256: sha,
        chunk_size: DEFAULT_CHUNK_SIZE,
        relative_path: relative_path.to_string(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;
    use tokio::io::AsyncWriteExt;

    #[tokio::test]
    async fn send_then_receive_roundtrip() {
        let dir = std::env::temp_dir().join(format!("omni-xfer-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let src = dir.join("src.bin");
        let data: Vec<u8> = (0..200_000u32).map(|i| (i % 251) as u8).collect();
        tokio::fs::write(&src, &data).await.unwrap();
        let sha = sha256_file(&src).await.unwrap();

        // 发送到内存缓冲
        let mut wire: Vec<u8> = Vec::new();
        send_file(&mut wire, &src, 0, 64 * 1024).await.unwrap();

        // 接收
        let mut reader = BufReader::new(Cursor::new(wire));
        let dst = dir.join("dst.bin");
        let n = receive_file(&mut reader, &dst, 0, data.len() as u64, &sha).await.unwrap();
        assert_eq!(n, data.len() as u64);
        assert_eq!(tokio::fs::read(&dst).await.unwrap(), data);
        assert!(!part_path(&dst).exists());

        let _ = tokio::fs::remove_dir_all(&dir).await;
    }

    #[tokio::test]
    async fn receive_detects_bad_checksum_and_keeps_part() {
        let dir = std::env::temp_dir().join(format!("omni-xfer-test2-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let src = dir.join("src.bin");
        tokio::fs::write(&src, b"hello world").await.unwrap();
        let mut wire: Vec<u8> = Vec::new();
        send_file(&mut wire, &src, 0, 1024).await.unwrap();
        let mut reader = BufReader::new(Cursor::new(wire));
        let dst = dir.join("dst.bin");
        let err = receive_file(&mut reader, &dst, 0, 11, "0000").await.unwrap_err();
        assert!(matches!(err, TransferError::Checksum(_)));
        assert!(!dst.exists(), "校验失败不应产出成品文件");
        assert!(part_path(&dst).exists());
        let _ = tokio::fs::remove_dir_all(&dir).await;
    }

    #[tokio::test]
    async fn resume_from_offset() {
        let dir = std::env::temp_dir().join(format!("omni-xfer-test3-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let src = dir.join("src.bin");
        let data: Vec<u8> = (0..100_000u32).map(|i| (i % 199) as u8).collect();
        tokio::fs::write(&src, &data).await.unwrap();
        let sha = sha256_file(&src).await.unwrap();

        let dst = dir.join("dst.bin");
        let offset = 40_000u64;
        let mut part = tokio::fs::File::create(part_path(&dst)).await.unwrap();
        part.write_all(&data[..offset as usize]).await.unwrap();
        part.flush().await.unwrap();
        drop(part);

        let mut wire: Vec<u8> = Vec::new();
        send_file(&mut wire, &src, offset, 16 * 1024).await.unwrap();
        let mut reader = BufReader::new(Cursor::new(wire));
        let n = receive_file(&mut reader, &dst, offset, data.len() as u64, &sha).await.unwrap();
        assert_eq!(n, data.len() as u64);
        assert_eq!(tokio::fs::read(&dst).await.unwrap(), data);
        let _ = tokio::fs::remove_dir_all(&dir).await;
    }
}
