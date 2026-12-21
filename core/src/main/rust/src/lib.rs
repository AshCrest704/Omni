//! Omni Native Core（Kotlin + Rust 混合架构的 Rust 侧）。
//!
//! ## 边界原则（对应开发文档第十章）
//!
//! - JNI 只做跨语言薄桥：不在这里做业务决策。
//! - 不在 FFI 边界传播 panic：所有导出函数都包在 `catch_unwind` 里，panic 转成错误码。
//! - 统一错误码（[`ErrorCode`]）与 ABI 版本（[`ABI_VERSION`]）。
//! - 文件访问**只收文件描述符**：由 Kotlin 通过 ContentResolver / SAF 拿到受控 fd，
//!   Rust 不解析 `content://`，也不绕过 Android 的授权机制。
//!
//! ## 模块划分
//!
//! - [`hash`]：流式 SHA-256（按块读，内存占用与文件大小无关）。
//! - [`jni_bridge`]：JNI 导出函数、参数校验、错误映射底稿。
//!
//! 阶段 2 起会按开发文档添加 `data`（JSON/CSV/XML/... 流式转换）、`archive` 等模块。

#![deny(clippy::undocumented_unsafe_blocks)]

pub mod archive;
pub mod data;
pub mod error;
pub mod hash;
pub mod jni_bridge;
pub mod subtitle;
pub mod transfer_bridge;

/// ABI 版本。必须与 Kotlin `OmniNative.ABI_VERSION` 一致。
///
/// 修改规则：
/// - 新增 JNI 函数：递增 patch（向后兼容）。
/// - 改变已有函数签名 / 返回串结构 / 错误码含义：递增 minor，Kotlin 侧需同步。
pub const ABI_VERSION: u32 = 5;

/// 原生库的语义版本（便于日志与排障）。
pub const VERSION: &str = env!("CARGO_PKG_VERSION");
