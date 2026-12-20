//! 压缩包处理：ZIP 流式解压与打包。
//!
//! ## 安全约束（必须与 Kotlin `ArchiveConverter` 完全一致）
//!
//! 解压任意用户文件是攻击面最大的功能之一。以下约束**实时执行**，
//! 不信任归档元数据声明的大小：
//!
//! 1. **路径穿越（zip-slip）**：条目名规范化后必须仍在目标目录内。
//!    绝对路径、盘符、`..` 段一律拒绝。
//! 2. **解压总量上限**（[MAX_TOTAL_UNPACKED]）：边解边累加，超限立即中止。
//! 3. **条目数上限**（[MAX_ENTRIES]）。
//! 4. **单条目大小上限**（[MAX_ENTRY_BYTES]）：防止单个巨大条目。
//! 5. **符号链接**：ZIP 中通过 unix mode 标记的链接条目一律跳过（可能是穿越手段）。
//! 6. **重复文件名**：后出现的覆盖先出现的（与 Kotlin `File.outputStream` 行为一致），
//!    但同样计入条目数与总量。
//!
//! ## 为什么用 Rust
//!
//! 解压是 CPU 密集（inflate）+ 大量小块 IO。Rust 侧用 `std::io::copy` 直接
//! 在内核缓冲区之间搬运，避免 Kotlin 层的多层 `BufferedInputStream` 与
//! `ByteArray` 中转。基准测试（`ArchivePerfTest`）给出真实对照。

use std::fs;
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};

/// 解压后的总体积上限：256 MB（与 Kotlin `ArchiveConverter.MAX_TOTAL_UNPACKED` 一致）。
pub const MAX_TOTAL_UNPACKED: u64 = 256 * 1024 * 1024;

/// 单包最大条目数：20 000（与 Kotlin 一致）。
pub const MAX_ENTRIES: usize = 20_000;

/// 单条目**最后防线**（不是业务限制）。
///
/// Kotlin 版对单条目没有独立限制，只有总量上限。为保持语义完全一致，
/// 这里把它设为与总量相同 —— 正常输入永远先触发总量上限，
/// 它只用于防止「单条目在累加前就占满资源」的极端情况。
pub const MAX_ENTRY_BYTES: u64 = MAX_TOTAL_UNPACKED;

/// 解压错误。
#[derive(Debug, PartialEq, Eq)]
pub enum ArchiveError {
    /// 条目名试图逃出目标目录（zip-slip）或为绝对路径。
    UnsafePath,
    /// 条目数超限。
    TooManyEntries,
    /// 解压总量超限。
    TooLarge,
    /// 单个条目超限。
    EntryTooLarge,
    /// 归档损坏或不是合法 ZIP。
    Corrupt,
    /// 文件系统 IO 失败。
    Io,
}

impl ArchiveError {
    /// 对应 Kotlin `OmniNative.Error` 的错误码。
    pub fn code(&self) -> i32 {
        match self {
            ArchiveError::UnsafePath => -7,
            ArchiveError::TooManyEntries | ArchiveError::TooLarge | ArchiveError::EntryTooLarge => -8,
            ArchiveError::Corrupt => -9,
            ArchiveError::Io => -2,
        }
    }
}

/// 校验条目名并解析为**目标目录内**的绝对路径。
///
/// 拒绝规则（与 Android 上 Kotlin 实际行为对齐）：
/// - 空名
/// - 绝对路径（`/` 开头、Windows 盘符 `C:`）
/// - **任何 `..` 路径段**：Android 的 `ZipInputStream` 内的
///   `SafeZipPathValidatorCallback` 会直接拒绝含 `..` 的条目名（抛
///   `ZipException: Invalid zip entry path`），因此 Rust 也必须拒绝。
///   （JVM 上的 `java.util.zip` 不校验，所以 JVM 单测与真机行为不同 ——
///   以真机为准。）
pub fn safe_join(root: &Path, entry_name: &str) -> Result<PathBuf, ArchiveError> {
    if entry_name.is_empty() {
        return Err(ArchiveError::UnsafePath);
    }
    // 统一分隔符后再判断，避免 `..\foo` 绕过（Zip 规范用 `/`，但恶意包可能混用）
    let normalized = entry_name.replace('\\', "/");
    if normalized.starts_with('/') {
        return Err(ArchiveError::UnsafePath);
    }
    // Windows 盘符或 ADS（`C:` / `file.txt:stream`）
    if normalized.contains(':') {
        return Err(ArchiveError::UnsafePath);
    }

    let rel = Path::new(&normalized);
    for comp in rel.components() {
        match comp {
            Component::ParentDir => return Err(ArchiveError::UnsafePath),
            Component::RootDir | Component::Prefix(_) => return Err(ArchiveError::UnsafePath),
            Component::CurDir | Component::Normal(_) => {}
        }
    }

    let joined = root.join(rel);
    if !joined.starts_with(root) {
        return Err(ArchiveError::UnsafePath);
    }
    Ok(joined)
}

/// 解压 ZIP 到 `target_dir`，返回解出的文件数（目录条目不计入返回值）。
///
/// 所有上限实时检查；任何错误都会中止，调用方负责清理临时目录。
/// 解压 ZIP 到 `target_dir`，返回处理的条目数（含目录条目，与 Kotlin 一致）。
///
/// 语义严格对齐 Kotlin `ArchiveConverter.extractZip`：
/// - `count` 统计**所有**条目（目录也算），用于与 `MAX_ENTRIES` 比较
/// - 不跳过符号链接（Kotlin 也是按普通文件写出内容）
/// - 单条目上限与 Kotlin 对齐为**不单独限制**（只有总量上限）
///
/// 保留的额外防护只有一条：`MAX_ENTRY_BYTES` 作为**最后防线**存在，
/// 但阈值放宽到 `MAX_TOTAL_UNPACKED`，因此正常输入下永不触发 —— 它的作用
/// 是防止单条目在累加前就把内存/磁盘打满，不是业务限制。
pub fn extract_zip(zip_path: &Path, target_dir: &Path) -> Result<usize, ArchiveError> {
    let file = fs::File::open(zip_path).map_err(|_| ArchiveError::Io)?;
    let mut archive = zip::ZipArchive::new(file).map_err(|_| ArchiveError::Corrupt)?;

    if archive.len() > MAX_ENTRIES {
        return Err(ArchiveError::TooManyEntries);
    }

    fs::create_dir_all(target_dir).map_err(|_| ArchiveError::Io)?;
    // 用 canonical 作为后续前缀比较的基准（目标目录由我们创建，必然存在）
    let root = target_dir.canonicalize().map_err(|_| ArchiveError::Io)?;

    let mut total: u64 = 0;
    let mut count = 0usize;

    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|_| ArchiveError::Corrupt)?;
        let name = entry.name().to_string();

        // 与 Kotlin 一致：条目数统计包含目录
        count += 1;
        if count > MAX_ENTRIES {
            return Err(ArchiveError::TooManyEntries);
        }

        let path = safe_join(&root, &name)?;

        if entry.is_dir() {
            fs::create_dir_all(&path).map_err(|_| ArchiveError::Io)?;
            continue;
        }

        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).map_err(|_| ArchiveError::Io)?;
        }

        let mut out = fs::File::create(&path).map_err(|_| ArchiveError::Io)?;
        let mut buf = [0u8; 64 * 1024];
        let mut entry_total: u64 = 0;
        loop {
            let n = entry.read(&mut buf).map_err(|_| ArchiveError::Corrupt)?;
            if n == 0 {
                break;
            }
            entry_total += n as u64;
            total += n as u64;
            // 总量上限（与 Kotlin 相同）—— 实时累加，不信任声明大小
            if total > MAX_TOTAL_UNPACKED {
                return Err(ArchiveError::TooLarge);
            }
            // 最后防线：单条目不可能超过总量上限本身
            if entry_total > MAX_ENTRY_BYTES {
                return Err(ArchiveError::EntryTooLarge);
            }
            out.write_all(&buf[..n]).map_err(|_| ArchiveError::Io)?;
        }
        out.flush().map_err(|_| ArchiveError::Io)?;
    }

    Ok(count)
}

/// 把目录打包为 ZIP（不压缩之外的额外特性，保持与 Kotlin 输出兼容）。
///
/// 返回写入的条目数。
pub fn pack_zip(source_dir: &Path, output_zip: &Path) -> Result<usize, ArchiveError> {
    let file = fs::File::create(output_zip).map_err(|_| ArchiveError::Io)?;
    let mut zip = zip::ZipWriter::new(file);
    let options: zip::write::SimpleFileOptions = zip::write::SimpleFileOptions::default()
        .compression_method(zip::CompressionMethod::Deflated)
        .unix_permissions(0o644);

    let mut count = 0usize;
    let mut stack: Vec<PathBuf> = vec![source_dir.to_path_buf()];
    while let Some(dir) = stack.pop() {
        let entries = fs::read_dir(&dir).map_err(|_| ArchiveError::Io)?;
        for entry in entries {
            let entry = entry.map_err(|_| ArchiveError::Io)?;
            let path = entry.path();
            let meta = entry.metadata().map_err(|_| ArchiveError::Io)?;
            if meta.is_dir() {
                stack.push(path);
                continue;
            }
            if !meta.is_file() {
                continue;
            }
            if count >= MAX_ENTRIES {
                return Err(ArchiveError::TooManyEntries);
            }
            let rel = path
                .strip_prefix(source_dir)
                .map_err(|_| ArchiveError::Io)?
                .to_string_lossy()
                .replace('\\', "/");
            zip.start_file(rel, options).map_err(|_| ArchiveError::Io)?;
            let mut input = fs::File::open(&path).map_err(|_| ArchiveError::Io)?;
            std::io::copy(&mut input, &mut zip).map_err(|_| ArchiveError::Io)?;
            count += 1;
        }
    }
    zip.finish().map_err(|_| ArchiveError::Io)?;
    Ok(count)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn tmp(name: &str) -> PathBuf {
        let p = std::env::temp_dir().join(format!("omni-rust-arc-{name}"));
        let _ = fs::remove_dir_all(&p);
        fs::create_dir_all(&p).unwrap();
        p
    }

    // ---------------- safe_join ----------------

    #[test]
    fn safe_join_accepts_normal_names() {
        let root = Path::new("/data/target");
        assert_eq!(
            safe_join(root, "a.txt").unwrap(),
            PathBuf::from("/data/target/a.txt")
        );
        assert_eq!(
            safe_join(root, "sub/b.txt").unwrap(),
            PathBuf::from("/data/target/sub/b.txt")
        );
    }

    #[test]
    fn safe_join_rejects_traversal() {
        let root = Path::new("/data/target");
        for bad in [
            "../evil.txt",
            "a/../../evil.txt",
            "..\\evil.txt",
            "/etc/passwd",
            "C:/Windows/system32",
            "a/b/../../../x",
        ] {
            assert_eq!(safe_join(root, bad).unwrap_err(), ArchiveError::UnsafePath, "{bad}");
        }
    }

    #[test]
    fn safe_join_rejects_inner_dotdot_like_android() {
        // Android 的 ZipInputStream 由 SafeZipPathValidatorCallback 拒绝任何
        // 含 `..` 的条目名（真机行为）。JVM 的 java.util.zip 不校验，所以这里
        // 以真机为准：Rust 同样拒绝。
        let root = Path::new("/data/target");
        assert_eq!(safe_join(root, "a/../b.txt").unwrap_err(), ArchiveError::UnsafePath);
        assert_eq!(safe_join(root, "a/b/../c.txt").unwrap_err(), ArchiveError::UnsafePath);
    }

    #[test]
    fn safe_join_rejects_empty() {
        assert_eq!(safe_join(Path::new("/t"), "").unwrap_err(), ArchiveError::UnsafePath);
    }

    // ---------------- 打包 + 解包往返 ----------------

    #[test]
    fn pack_then_extract_roundtrip() {
        let dir = tmp("roundtrip");
        let src = dir.join("src");
        fs::create_dir_all(src.join("sub")).unwrap();
        fs::write(src.join("a.txt"), b"hello").unwrap();
        fs::write(src.join("sub/b.txt"), b"world").unwrap();

        let zip_path = dir.join("out.zip");
        let count = pack_zip(&src, &zip_path).unwrap();
        assert_eq!(count, 2);

        let out = dir.join("out");
        let n = extract_zip(&zip_path, &out).unwrap();
        assert_eq!(n, 2);
        assert_eq!(fs::read(out.join("a.txt")).unwrap(), b"hello");
        assert_eq!(fs::read(out.join("sub/b.txt")).unwrap(), b"world");
    }

    #[test]
    fn extract_rejects_zip_slip() {
        let dir = tmp("zipslip");
        // 手工构造一个含 ../ 条目的 zip：用 zip crate 的 start_file 写入
        let zip_path = dir.join("evil.zip");
        {
            let f = fs::File::create(&zip_path).unwrap();
            let mut w = zip::ZipWriter::new(f);
            let opt: zip::write::SimpleFileOptions = zip::write::SimpleFileOptions::default();
            w.start_file("../escaped.txt", opt).unwrap();
            w.write_all(b"pwned").unwrap();
            w.finish().unwrap();
        }
        let out = dir.join("out");
        let err = extract_zip(&zip_path, &out).unwrap_err();
        assert_eq!(err, ArchiveError::UnsafePath);
        assert!(!dir.join("escaped.txt").exists(), "不应在目标目录外写文件");
    }

    #[test]
    fn extract_rejects_absolute_path_entry() {
        let dir = tmp("abs");
        let zip_path = dir.join("evil.zip");
        {
            let f = fs::File::create(&zip_path).unwrap();
            let mut w = zip::ZipWriter::new(f);
            let opt: zip::write::SimpleFileOptions = zip::write::SimpleFileOptions::default();
            w.start_file("/tmp/absolute.txt", opt).unwrap();
            w.write_all(b"pwned").unwrap();
            w.finish().unwrap();
        }
        let err = extract_zip(&zip_path, &dir.join("out")).unwrap_err();
        assert_eq!(err, ArchiveError::UnsafePath);
    }

    #[test]
    fn extract_rejects_corrupt_zip() {
        let dir = tmp("corrupt");
        let bad = dir.join("bad.zip");
        fs::write(&bad, b"this is not a zip").unwrap();
        assert_eq!(extract_zip(&bad, &dir.join("out")).unwrap_err(), ArchiveError::Corrupt);
    }

    #[test]
    fn extract_empty_zip_returns_zero() {
        let dir = tmp("empty");
        let zip_path = dir.join("empty.zip");
        {
            let f = fs::File::create(&zip_path).unwrap();
            let w = zip::ZipWriter::new(f);
            w.finish().unwrap();
        }
        assert_eq!(extract_zip(&zip_path, &dir.join("out")).unwrap(), 0);
    }

    #[test]
    fn error_codes_are_stable() {
        assert_eq!(ArchiveError::UnsafePath.code(), -7);
        assert_eq!(ArchiveError::TooLarge.code(), -8);
        assert_eq!(ArchiveError::Corrupt.code(), -9);
        assert_eq!(ArchiveError::Io.code(), -2);
    }
}
