//! 流式哈希：只按固定大小块读取，内存占用与文件大小无关。
//!
//! 这是阶段 1 的第一个真实 Rust 能力，用来打通「Kotlin 拿 fd → Rust 流式处理
//! → 返回校验和」的完整链路；后续的 JSON/CSV/ZIP 迁移沿用同一条数据通路。

use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};

/// 每次读取的块大小：64 KiB 足以摊薄 syscall 开销，又不会让并发时的峰值内存失控。
const CHUNK: usize = 64 * 1024;

/// 读取 `file` 的全部字节并计算 SHA-256，返回小写十六进制字符串。
pub fn sha256_reader<R: Read>(mut reader: R) -> std::io::Result<String> {
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; CHUNK];
    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex(&hasher.finalize()))
}

/// 计算一个已有文件的 SHA-256。完成后把文件指针留在读写位置不变的地方，
/// 避免污染调用方的游标；出错时返回 `io::Error`。
///
/// 注意：这个函数接收的是 `&mut File`。调用方如果用 `File::from_raw_fd` 包装
/// Kotlin 传来的 fd，**不能**让它在此函数结束时关闭 fd —— 见 `jni_bridge`
/// 里的 fd 复制策略（dup 后再交给 Rust）。
pub fn sha256_file(file: &mut File) -> std::io::Result<String> {
    let original = file.stream_position()?;
    file.seek(SeekFrom::Start(0))?;
    let result = sha256_reader(&mut *file);
    // 即使计算失败也尝试恢复游标，避免影响后续读取。
    let _ = file.seek(SeekFrom::Start(original));
    result
}

/// 把 32 字节 digest 编码成 64 个字符的小写十六进制字符串。
pub fn hex(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    #[test]
    fn sha256_empty() {
        let digest = sha256_reader(Cursor::new(Vec::<u8>::new())).unwrap();
        assert_eq!(
            digest,
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
    }

    #[test]
    fn sha256_abc() {
        let digest = sha256_reader(Cursor::new(b"abc".to_vec())).unwrap();
        assert_eq!(
            digest,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn sha256_reader_streams_large_input() {
        // 1 MiB 全 0 字节：验证跨多个 CHUNK 的读取路径。
        let digest = sha256_reader(Cursor::new(vec![0u8; 1024 * 1024])).unwrap();
        assert_eq!(
            digest,
            "30e14955ebf1352266dc2ff8067e68104607e750abb9d3b36582b8af909fcb58"
        );
    }
}
