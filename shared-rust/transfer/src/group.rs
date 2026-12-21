//! 群发任务进度（阶段 4）：按任务 ID 隔离的进度表。
//!
//! ## 为什么不能复用单会话的全局原子量
//!
//! 阶段 3 的 [`crate::progress`] 是全局单例，只支持「同一时刻一个会话」。
//! 群发是**并发多连接**：每个目标设备一条独立会话，进度必须按目标隔离，
//! 否则 UI 上三个设备会共用一个进度条（错得离谱，且会让用户判断不了谁卡住了）。
//!
//! 这里用 `Mutex<HashMap<task_id, Progress>>`：
//! - 写入只发生在每次分块/阶段变化，锁竞争可忽略；
//! - 读取由 UI 每 200ms 轮询一次，拷贝快照后立即释放锁，不长时间持锁。
//!
//! ## 任务 ID 约定
//!
//! `task_id` 由调用方给出，群发时用「目标地址:端口」——
//! 天然唯一、稳定，UI 可以直接拿它和设备列表对齐。

use std::collections::HashMap;
use std::sync::Mutex;

use crate::progress::{Phase, Progress};

/// 一个群发任务的状态快照。
#[derive(Debug, Clone, PartialEq)]
pub struct GroupEntry {
    pub task_id: String,
    pub progress: Progress,
    /// 结果：`running` / `done` / `failed` / `cancelled`
    pub status: String,
    /// 失败原因（可空）。
    pub error: String,
}

impl GroupEntry {
    /// 编码成 `taskId|phase|bytes|total|idx|count|status|error`（一行一个任务）。
    pub fn encode(&self) -> String {
        format!(
            "{}|{}|{}|{}|{}|{}|{}|{}",
            self.task_id,
            self.progress.phase.as_str(),
            self.progress.bytes,
            self.progress.total,
            self.progress.file_index,
            self.progress.file_count,
            self.status,
            self.error,
        )
    }
}

/// 按任务隔离的进度表。
pub struct GroupRegistry {
    inner: Mutex<HashMap<String, GroupEntry>>,
}

impl GroupRegistry {
    pub fn new() -> Self {
        Self { inner: Mutex::new(HashMap::new()) }
    }

    /// 开始一批任务（清空旧状态）。
    pub fn begin(&self, task_ids: impl IntoIterator<Item = String>) {
        let mut map = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        map.clear();
        for id in task_ids {
            map.insert(
                id.clone(),
                GroupEntry {
                    task_id: id,
                    progress: Progress {
                        phase: Phase::Connecting,
                        bytes: 0,
                        total: 0,
                        file_index: 0,
                        file_count: 0,
                    },
                    status: "running".into(),
                    error: String::new(),
                },
            );
        }
    }

    /// 更新某任务的状态字段。
    pub fn update(&self, task_id: &str, f: impl FnOnce(&mut GroupEntry)) {
        let mut map = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(entry) = map.get_mut(task_id) {
            f(entry);
        }
    }

    /// 推进某任务的已传字节。
    pub fn add_bytes(&self, task_id: &str, n: u64) {
        self.update(task_id, |e| {
            e.progress.bytes = e.progress.bytes.saturating_add(n);
            e.progress.phase = Phase::Transferring;
        });
    }

    /// 完成 / 失败收尾。
    pub fn finish(&self, task_id: &str, status: &str, error: &str) {
        self.update(task_id, |e| {
            e.status = status.to_string();
            e.error = error.to_string();
            e.progress.phase = match status {
                "done" => Phase::Done,
                "cancelled" => Phase::Cancelled,
                _ => Phase::Failed,
            };
            if status == "done" {
                e.progress.bytes = e.progress.total;
            }
        });
    }

    /// 快照（按 task_id 排序，保证 UI 每次顺序稳定）。
    pub fn snapshot(&self) -> Vec<GroupEntry> {
        let map = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let mut out: Vec<GroupEntry> = map.values().cloned().collect();
        out.sort_by(|a, b| a.task_id.cmp(&b.task_id));
        out
    }

    /// 全部完成？
    pub fn all_finished(&self) -> bool {
        let map = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        map.values().all(|e| e.status != "running")
    }
}

impl Default for GroupRegistry {
    fn default() -> Self {
        Self::new()
    }
}

/// 全局群发进度表（同一时刻只支持一批，够阶段 4 用）。
pub fn group() -> &'static GroupRegistry {
    use std::sync::OnceLock;
    static REG: OnceLock<GroupRegistry> = OnceLock::new();
    REG.get_or_init(GroupRegistry::new)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn begin_and_finish() {
        let reg = GroupRegistry::new();
        reg.begin(vec!["a:1".to_string(), "b:2".to_string()]);
        assert_eq!(reg.snapshot().len(), 2);
        assert!(!reg.all_finished());

        reg.add_bytes("a:1", 100);
        reg.finish("a:1", "done", "");
        reg.finish("b:2", "failed", "拒绝");

        let snap = reg.snapshot();
        assert_eq!(snap[0].task_id, "a:1");
        assert_eq!(snap[0].status, "done");
        assert_eq!(snap[0].progress.bytes, snap[0].progress.total);
        assert_eq!(snap[1].status, "failed");
        assert_eq!(snap[1].error, "拒绝");
        assert!(reg.all_finished());
    }

    #[test]
    fn encode_has_eight_fields() {
        let reg = GroupRegistry::new();
        reg.begin(vec!["x:9".to_string()]);
        let e = reg.snapshot().into_iter().next().unwrap();
        assert_eq!(e.encode().split('|').count(), 8);
    }
}
