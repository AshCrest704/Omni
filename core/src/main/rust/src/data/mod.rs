//! 流式数据处理。
//!
//! ## 与 Kotlin `DataConverter` 的关系
//!
//! Kotlin 侧是「整文件读入 → 构建 `Node` 树 → 输出字符串」，对大型文件会产生
//! 与文件大小同阶的内存峰值（开发文档 6.5 指出的核心问题）。
//!
//! 本模块提供**逐记录流式**实现：内存占用只与单条记录大小相关。每种格式的
//! 输出必须与 Kotlin 实现语义一致，由差分测试（Kotlin 侧 `RustDataConverterTest`）
//! 逐字节比对保证。
//!
//! 阶段 2 先落地 JSONL（最典型的行式格式，且有性能基线）。

pub mod json;
pub mod jsonl;

pub use jsonl::{DataError, json_array_to_jsonl, jsonl_to_json};

/// JSONL 的默认单行上限，供 Kotlin 侧在错误映射时引用。
pub const MAX_LINE_BYTES: usize = jsonl::MAX_LINE_BYTES;
