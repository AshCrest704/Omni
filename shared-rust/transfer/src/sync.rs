//! 目录增量同步（阶段 5）：清单、差异、冲突检测。
//!
//! ## 设计原则（文档 18.6.3）
//!
//! **默认只做预览，不静默执行**。冲突、删除、覆盖必须由用户逐项确认。
//!
//! ## 三层结构
//!
//! 1. [`ManifestEntry`] / [`Manifest`]：一个目录的「内容快照」——
//!    相对路径 + 大小 + SHA-256 + 修改时间。
//! 2. [`diff`]：两份清单比较，产出 [`Change`] 列表（新增 / 修改 / 删除）。
//! 3. [`detect_conflicts`]：找出「双方都改过」的条目，必须人工决策。
//!
//! ## 为什么用 SHA-256 而不是只看大小/时间
//!
//! 大小和时间戳都可能巧合相撞（尤其从同一份备份恢复的文件），
//! 只看它们会把「内容不同」误判成「没变」，同步就变成静默覆盖。
//! SHA-256 是唯一可靠的判据，代价是扫描要读一遍文件 —— 对个人设备可接受。

use std::path::{Component, Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::{Result, TransferError};

/// 清单里的一个文件。
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ManifestEntry {
    /// 相对路径（始终用 `/` 分隔，跨平台一致）。
    pub relative_path: String,
    pub size: u64,
    pub sha256: String,
    /// 修改时间（毫秒，仅作展示与快速预筛，不参与判等）。
    pub mtime_ms: u64,
}

/// 一份目录清单。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Manifest {
    pub entries: Vec<ManifestEntry>,
}

impl Manifest {
    /// 按相对路径索引，方便比对。
    pub fn by_path(&self) -> std::collections::HashMap<&str, &ManifestEntry> {
        self.entries
            .iter()
            .map(|e| (e.relative_path.as_str(), e))
            .collect()
    }
}

/// 单条变更。
#[derive(Debug, Clone, PartialEq)]
pub enum Change {
    /// 对端没有 / 本地新增 → 需要上传。
    Added(ManifestEntry),
    /// 内容不同 → 需要上传（是否允许覆盖由上层决定）。
    Modified(ManifestEntry),
    /// 对端有、本地没有 → 删除（**默认不执行**，必须确认）。
    Deleted(String),
}

/// 变更类型名（UI 展示用）。
impl Change {
    pub fn kind(&self) -> &'static str {
        match self {
            Change::Added(_) => "added",
            Change::Modified(_) => "modified",
            Change::Deleted(_) => "deleted",
        }
    }

    pub fn path(&self) -> &str {
        match self {
            Change::Added(e) | Change::Modified(e) => &e.relative_path,
            Change::Deleted(p) => p,
        }
    }
}

/// 扫描目录，生成清单（递归，跳过符号链接）。
///
/// 上限：`max_files` 个文件、`max_depth` 层深度，避免误选超大目录。
pub async fn scan(
    root: &Path,
    max_files: usize,
    max_depth: usize,
) -> Result<Manifest> {
    let mut entries = Vec::new();
    scan_inner(root, root, 0, max_depth, max_files, &mut entries).await?;
    entries.sort_by(|a, b| a.relative_path.cmp(&b.relative_path));
    Ok(Manifest { entries })
}

async fn scan_inner(
    root: &Path,
    dir: &Path,
    depth: usize,
    max_depth: usize,
    max_files: usize,
    out: &mut Vec<ManifestEntry>,
) -> Result<()> {
    if depth > max_depth || out.len() >= max_files {
        return Ok(());
    }
    let mut rd = tokio::fs::read_dir(dir).await?;
    while let Some(entry) = rd.next_entry().await? {
        if out.len() >= max_files {
            break;
        }
        let ft = entry.file_type().await?;
        // 不跟随符号链接：避免把目录树扫成环，也避免越界读取
        if ft.is_symlink() {
            continue;
        }
        let path = entry.path();
        if ft.is_dir() {
            Box::pin(scan_inner(root, &path, depth + 1, max_depth, max_files, out)).await?;
        } else if ft.is_file() {
            let rel = path
                .strip_prefix(root)
                .map_err(|_| TransferError::Protocol("相对路径计算失败".into()))?;
            let rel_str = normalize_relative(rel)?;
            let meta = entry.metadata().await?;
            let sha = crate::transfer::sha256_file(&path).await?;
            let mtime_ms = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|d| d.as_millis() as u64)
                .unwrap_or(0);
            out.push(ManifestEntry {
                relative_path: rel_str,
                size: meta.len(),
                sha256: sha,
                mtime_ms,
            });
        }
    }
    Ok(())
}

/// 把平台路径规范成 `a/b/c` 形式，并做安全校验。
///
/// 拒绝：绝对路径、`..`、空段、Windows 盘符、NUL。
pub fn normalize_relative(p: &Path) -> Result<String> {
    let mut parts = Vec::new();
    for comp in p.components() {
        match comp {
            Component::Normal(os) => {
                let s = os
                    .to_str()
                    .ok_or_else(|| TransferError::Protocol("路径不是合法 UTF-8".into()))?;
                if s.is_empty() || s.contains('\0') {
                    return Err(TransferError::Protocol("路径含非法字符".into()));
                }
                parts.push(s.to_string());
            }
            Component::CurDir => {}
            // 绝对路径 / 上级目录 / 盘符一律拒绝（防目录穿越）
            _ => {
                return Err(TransferError::Protocol(format!(
                    "不安全的相对路径：{}",
                    p.display()
                )))
            }
        }
    }
    if parts.is_empty() {
        return Err(TransferError::Protocol("空路径".into()));
    }
    Ok(parts.join("/"))
}

/// 校验一个「来自对端」的字符串相对路径，返回安全的本地拼接路径。
pub fn safe_join(root: &Path, relative: &str) -> Result<PathBuf> {
    let mut out = root.to_path_buf();
    for seg in relative.split('/') {
        if seg.is_empty() || seg == "." || seg == ".." {
            return Err(TransferError::Protocol(format!("不安全路径段：{seg}")));
        }
        if seg.contains('\\') || seg.contains('\0') || seg.contains(':') {
            return Err(TransferError::Protocol(format!("路径段含非法字符：{seg}")));
        }
        out.push(seg);
    }
    Ok(out)
}

/// map → local 的差异：产出「需要推给对端」的变更。
///
/// `local`：本机清单；`remote`：对端清单。
///
/// - 对端没有 → `Added`
/// - 两边都有但哈希不同 → `Modified`
/// - 对端有、本机没有 → `Deleted`（**默认不执行**）
pub fn diff(local: &Manifest, remote: &Manifest) -> Vec<Change> {
    let local_map = local.by_path();
    let remote_map = remote.by_path();
    let mut out = Vec::new();

    for (path, l) in &local_map {
        match remote_map.get(path) {
            None => out.push(Change::Added((*l).clone())),
            Some(r) => {
                if r.sha256 != l.sha256 || r.size != l.size {
                    out.push(Change::Modified((*l).clone()));
                }
            }
        }
    }
    for path in remote_map.keys() {
        if !local_map.contains_key(path) {
            out.push(Change::Deleted((*path).to_string()));
        }
    }
    out.sort_by(|a, b| a.path().cmp(b.path()));
    out
}

/// 冲突：两边都相对「基线」改过同一条目。
///
/// 双向同步才需要基线；单向推送时基线 = 对端清单，
/// 因此「本机改了、对端也改了」= 本机哈希 ≠ 对端哈希 且 对端 ≠ 基线。
///
/// 这里提供最常用的一种判定：`local` 与 `remote` 都有、且哈希都不同于 `base`。
pub fn detect_conflicts(
    local: &Manifest,
    remote: &Manifest,
    base: &Manifest,
) -> Vec<String> {
    let l = local.by_path();
    let r = remote.by_path();
    let b = base.by_path();
    let mut out = Vec::new();
    for (path, local_entry) in &l {
        let (Some(remote_entry), Some(base_entry)) = (r.get(path), b.get(path)) else {
            continue;
        };
        let local_changed = local_entry.sha256 != base_entry.sha256;
        let remote_changed = remote_entry.sha256 != base_entry.sha256;
        if local_changed && remote_changed && local_entry.sha256 != remote_entry.sha256 {
            out.push((*path).to_string());
        }
    }
    out.sort();
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(path: &str, sha: &str) -> ManifestEntry {
        ManifestEntry {
            relative_path: path.to_string(),
            size: 1,
            sha256: sha.to_string(),
            mtime_ms: 0,
        }
    }

    fn manifest(items: &[(&str, &str)]) -> Manifest {
        Manifest {
            entries: items.iter().map(|(p, s)| entry(p, s)).collect(),
        }
    }

    #[test]
    fn diff_finds_added_modified_deleted() {
        let local = manifest(&[("a.txt", "1"), ("b.txt", "2"), ("c.txt", "3")]);
        let remote = manifest(&[("a.txt", "1"), ("b.txt", "9")]);
        let changes = diff(&local, &remote);
        let kinds: Vec<(&str, &str)> = changes.iter().map(|c| (c.kind(), c.path())).collect();
        assert_eq!(
            kinds,
            vec![("modified", "b.txt"), ("added", "c.txt")],
        );
    }

    #[test]
    fn diff_reports_deleted_when_remote_has_extra() {
        let local = manifest(&[("a.txt", "1")]);
        let remote = manifest(&[("a.txt", "1"), ("gone.txt", "2")]);
        let changes = diff(&local, &remote);
        assert_eq!(changes.len(), 1);
        assert_eq!(changes[0].kind(), "deleted");
        assert_eq!(changes[0].path(), "gone.txt");
    }

    #[test]
    fn conflicts_when_both_changed_differently() {
        let base = manifest(&[("a.txt", "0")]);
        let local = manifest(&[("a.txt", "1")]);
        let remote = manifest(&[("a.txt", "2")]);
        assert_eq!(detect_conflicts(&local, &remote, &base), vec!["a.txt".to_string()]);
    }

    #[test]
    fn no_conflict_when_only_local_changed() {
        let base = manifest(&[("a.txt", "0")]);
        let local = manifest(&[("a.txt", "1")]);
        let remote = manifest(&[("a.txt", "0")]);
        assert!(detect_conflicts(&local, &remote, &base).is_empty());
    }

    #[test]
    fn normalize_relative_rejects_traversal() {
        assert!(normalize_relative(Path::new("../etc/passwd")).is_err());
        assert!(normalize_relative(Path::new("/abs/path")).is_err());
        assert_eq!(
            normalize_relative(Path::new("a/b/c.txt")).unwrap(),
            "a/b/c.txt"
        );
    }

    #[test]
    fn safe_join_rejects_bad_segments() {
        let root = Path::new("/tmp/root");
        assert!(safe_join(root, "../x").is_err());
        assert!(safe_join(root, "a/../b").is_err());
        assert!(safe_join(root, "a/b.txt").is_ok());
        assert!(safe_join(root, "C:/x").is_err());
    }
}
