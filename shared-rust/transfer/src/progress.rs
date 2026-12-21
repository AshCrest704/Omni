//! 传输进度与取消：跨 JNI 的轻量共享状态。
//!
//! ## 为什么用「全局原子量 + 轮询」而不是回调
//!
//! 传输在 Rust 的阻塞调用里跑（JNI 同步模型），把进度回调桥到 Kotlin 需要全局引用
//! 表 + AttachCurrentThread，既复杂又容易泄漏。这里改用最朴素的做法：
//!
//! - Rust 侧在分块循环里更新几个原子量（已传字节 / 总字节 / 文件序号 / 状态）；
//! - Kotlin 侧用 `nativeTransferProgress()` 每 200~300ms 轮询一次，写进 ViewModel。
//!
//! 这满足「实时进度」的需求，又不会给 FFI 引入线程安全的复杂度。
//! 取消同理：Kotlin 调 `nativeTransferCancel()` 置位，Rust 在块边界检查并终止。
//!
//! ## 局限（诚实记录）
//!
//! - 同一时刻只支持一个活动会话（原子量是全局单例）。阶段 3 的会话是串行的，
//!   并发会话要等队列调度器落地后再改成分会话表。

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::Duration;
use tokio::time::sleep;

/// 会话状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Phase {
    Idle,
    Connecting,
    Waiting,
    Transferring,
    Verifying,
    Done,
    Cancelled,
    Failed,
}

impl Phase {
    pub fn as_str(self) -> &'static str {
        match self {
            Phase::Idle => "idle",
            Phase::Connecting => "connecting",
            Phase::Waiting => "waiting",
            Phase::Transferring => "transferring",
            Phase::Verifying => "verifying",
            Phase::Done => "done",
            Phase::Cancelled => "cancelled",
            Phase::Failed => "failed",
        }
    }
}

static BYTES: AtomicU64 = AtomicU64::new(0);
static TOTAL: AtomicU64 = AtomicU64::new(0);
static FILE_INDEX: AtomicU64 = AtomicU64::new(0);
static FILE_COUNT: AtomicU64 = AtomicU64::new(0);
static PHASE: AtomicU64 = AtomicU64::new(0);
static CANCEL: AtomicBool = AtomicBool::new(false);
static PAUSE: AtomicBool = AtomicBool::new(false);

fn phase_to_u64(p: Phase) -> u64 {
    match p {
        Phase::Idle => 0,
        Phase::Connecting => 1,
        Phase::Waiting => 2,
        Phase::Transferring => 3,
        Phase::Verifying => 4,
        Phase::Done => 5,
        Phase::Cancelled => 6,
        Phase::Failed => 7,
    }
}

fn u64_to_phase(v: u64) -> Phase {
    match v {
        0 => Phase::Idle,
        1 => Phase::Connecting,
        2 => Phase::Waiting,
        3 => Phase::Transferring,
        4 => Phase::Verifying,
        5 => Phase::Done,
        6 => Phase::Cancelled,
        7 => Phase::Failed,
        _ => Phase::Idle,
    }
}

/// 一次会话的进度快照。
#[derive(Debug, Clone, PartialEq)]
pub struct Progress {
    pub phase: Phase,
    pub bytes: u64,
    pub total: u64,
    /// 当前第几个文件（从 0 开始）。
    pub file_index: u64,
    pub file_count: u64,
}

impl Progress {
    /// 编码成 `phase|bytes|total|fileIndex|fileCount`，便于一次性跨 JNI 传递。
    pub fn encode(&self) -> String {
        format!(
            "{}|{}|{}|{}|{}",
            self.phase.as_str(),
            self.bytes,
            self.total,
            self.file_index,
            self.file_count
        )
    }

    /// 从 JNI 串解析；格式非法返回 Idle。
    pub fn decode(s: &str) -> Self {
        let mut it = s.split('|');
        let phase = match it.next() {
            Some("connecting") => Phase::Connecting,
            Some("waiting") => Phase::Waiting,
            Some("transferring") => Phase::Transferring,
            Some("verifying") => Phase::Verifying,
            Some("done") => Phase::Done,
            Some("cancelled") => Phase::Cancelled,
            Some("failed") => Phase::Failed,
            _ => Phase::Idle,
        };
        let bytes = it.next().and_then(|v| v.parse().ok()).unwrap_or(0);
        let total = it.next().and_then(|v| v.parse().ok()).unwrap_or(0);
        let file_index = it.next().and_then(|v| v.parse().ok()).unwrap_or(0);
        let file_count = it.next().and_then(|v| v.parse().ok()).unwrap_or(0);
        Self { phase, bytes, total, file_index, file_count }
    }

    /// 进度百分比（0..=1）；总量未知时为 0。
    pub fn fraction(&self) -> f64 {
        if self.total == 0 {
            0.0
        } else {
            (self.bytes as f64 / self.total as f64).clamp(0.0, 1.0)
        }
    }
}

/// 开始一次新会话（清空计数与取消标志）。
pub fn begin(file_count: u64) {
    BYTES.store(0, Ordering::Relaxed);
    TOTAL.store(0, Ordering::Relaxed);
    FILE_INDEX.store(0, Ordering::Relaxed);
    FILE_COUNT.store(file_count, Ordering::Relaxed);
    CANCEL.store(false, Ordering::Relaxed);
    set_phase(Phase::Connecting);
}

/// 设置当前阶段。
pub fn set_phase(p: Phase) {
    PHASE.store(phase_to_u64(p), Ordering::Relaxed);
}

/// 声明即将传一个文件：设置总量并推进文件序号。
pub fn set_file(index: u64, size: u64) {
    FILE_INDEX.store(index, Ordering::Relaxed);
    TOTAL.store(size, Ordering::Relaxed);
    BYTES.store(0, Ordering::Relaxed);
}

/// 累加已传字节。
pub fn add_bytes(n: u64) {
    BYTES.fetch_add(n, Ordering::Relaxed);
}

/// 读取当前进度。
pub fn snapshot() -> Progress {
    Progress {
        phase: u64_to_phase(PHASE.load(Ordering::Relaxed)),
        bytes: BYTES.load(Ordering::Relaxed),
        total: TOTAL.load(Ordering::Relaxed),
        file_index: FILE_INDEX.load(Ordering::Relaxed),
        file_count: FILE_COUNT.load(Ordering::Relaxed),
    }
}

/// 请求取消（由 Kotlin 侧调用）。
pub fn request_cancel() {
    CANCEL.store(true, Ordering::Relaxed);
    set_phase(Phase::Cancelled);
}

/// 是否已请求取消。
pub fn is_cancelled() -> bool {
    CANCEL.load(Ordering::Relaxed)
}

/// 清除取消标志。
pub fn clear_cancel() {
    CANCEL.store(false, Ordering::Relaxed);
}

/// 暂停传输。
///
/// 语义：**挂起**而不是终止 —— 连接、偏移、已写字节全部保留，
/// 恢复后从中断点继续。块边界检查，不会切断半个块（文档 13.4「暂停/继续」）。
pub fn pause() {
    PAUSE.store(true, Ordering::Relaxed);
    set_phase(Phase::Waiting);
}

/// 继续传输（清除暂停标志，恢复分块循环）。
pub fn resume() {
    PAUSE.store(false, Ordering::Relaxed);
    set_phase(Phase::Transferring);
}

/// 是否处于暂停。
pub fn is_paused() -> bool {
    PAUSE.load(Ordering::Relaxed)
}

/// 等待恢复（在块边界调用；返回 false 表示已被取消）。
///
/// 用异步 sleep 轮询而不是阻塞：整个传输跑在 async 里，
/// 阻塞线程会连其他设备的群发一起卡住（群发是并发的）。
pub async fn wait_if_paused() -> bool {
    while PAUSE.load(Ordering::Relaxed) {
        sleep(Duration::from_millis(100)).await;
        if CANCEL.load(Ordering::Relaxed) {
            return false;
        }
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encode_decode_roundtrip() {
        let p = Progress {
            phase: Phase::Transferring,
            bytes: 1024,
            total: 4096,
            file_index: 1,
            file_count: 3,
        };
        assert_eq!(Progress::decode(&p.encode()), p);
        assert!((p.fraction() - 0.25).abs() < 1e-9);
    }

    #[test]
    fn decode_bad_input_is_idle() {
        let p = Progress::decode("garbage");
        assert_eq!(p.phase, Phase::Idle);
        assert_eq!(p.bytes, 0);
        assert_eq!(p.fraction(), 0.0);
    }

    #[test]
    fn cancel_flag_lifecycle() {
        clear_cancel();
        assert!(!is_cancelled());
        request_cancel();
        assert!(is_cancelled());
        assert_eq!(snapshot().phase, Phase::Cancelled);
        clear_cancel();
        assert!(!is_cancelled());
    }

    #[test]
    fn pause_resume_flags() {
        clear_cancel();
        resume();
        assert!(!is_paused());
        pause();
        assert!(is_paused());
        assert_eq!(snapshot().phase, Phase::Waiting);
        resume();
        assert!(!is_paused());
        assert_eq!(snapshot().phase, Phase::Transferring);
    }

    #[test]
    fn begin_resets_counters() {
        begin(5);
        assert_eq!(snapshot().file_count, 5);
        assert_eq!(snapshot().bytes, 0);
        set_file(2, 100);
        add_bytes(40);
        let p = snapshot();
        assert_eq!(p.file_index, 2);
        assert_eq!(p.total, 100);
        assert_eq!(p.bytes, 40);
    }
}
