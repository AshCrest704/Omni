//! 统一错误码（与 Kotlin `OmniNative.Error` 一一对应）。
//!
//! 0 表示成功；负数是错误。JNI 返回 `jint`（错误码），大块数据通过
//! Kotlin 侧预分配的 ByteArray 写回，避免让 Rust 直接构造 Java 对象。

/// 操作成功。
pub const OK: i32 = 0;
/// 参数为空或类型不对（例如 ByteArray 为 null）。
pub const ERR_INVALID_ARG: i32 = -1;
/// 文件描述符无效、不可读或复制 fd 失败。
pub const ERR_IO: i32 = -2;
/// 缓冲区长度不足，无法容纳结果。
pub const ERR_BUFFER_TOO_SMALL: i32 = -3;
/// 内部 panic 被捕获（不允许继续执行，调用方应按未知错误处理）。
pub const ERR_INTERNAL: i32 = -4;
/// 功能尚未实现（占位，阶段 2+ 会逐步替换）。
pub const ERR_UNSUPPORTED: i32 = -5;

/// 把错误码翻译成给日志看的字符串。只用于 Rust 内部/Rust 测试；
/// Kotlin 侧有自己的错误映射（保持两边文案解耦）。
pub fn describe(code: i32) -> &'static str {
    match code {
        OK => "ok",
        ERR_INVALID_ARG => "invalid argument",
        ERR_IO => "io error",
        ERR_BUFFER_TOO_SMALL => "buffer too small",
        ERR_INTERNAL => "internal error (panic caught)",
        ERR_UNSUPPORTED => "unsupported",
        _ => "unknown error",
    }
}
