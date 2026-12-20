//! JNI 导出函数：只做参数校验、fd 接入、`catch_unwind` 与返回值转换。
//!
//! ## 文件描述符的所有权约定
//!
//! Kotlin 侧通过 `ParcelFileDescriptor` / `FileDescriptor` 拿到原始 fd 后**先 `dup`**
//! 再交给 Rust；Rust 在本层用 `File::from_raw_fd` 接管并负责关闭那份**复制品**，
//! 原 fd 仍归 Kotlin 所有。这样两边都不会重复关闭，也不会泄漏。
//!
//! ## 为什么不直接传文件路径
//!
//! Android 10+ scoped storage 下用户选的可能是 `content://` URI，没有可访问的
//! 真实路径；拿 fd 是唯一同时覆盖 SAF 与普通文件的方式（开发文档 10.2）。

use crate::error::{ERR_INTERNAL, ERR_INVALID_ARG};
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// 把 hex 字符串写入 Kotlin 预分配的 byteArray，返回写入字节数或负错误码。
fn write_hex(env: &mut JNIEnv, out: &JByteArray, hex: &str) -> jint {
    let bytes = hex.as_bytes();
    let cap = match env.get_array_length(out) {
        Ok(n) if n >= 0 => n as usize,
        _ => return ERR_INVALID_ARG,
    };
    if cap < bytes.len() {
        return crate::error::ERR_BUFFER_TOO_SMALL;
    }
    let jbytes: Vec<i8> = bytes.iter().map(|&b| b as i8).collect();
    match env.set_byte_array_region(out, 0, &jbytes) {
        Ok(()) => bytes.len() as jint,
        Err(_) => ERR_INVALID_ARG,
    }
}

/// Unix：接管 fd 计算 SHA-256；非 Unix 返回不支持（不伪造能力）。
#[cfg(target_family = "unix")]
fn sha256_fd_to_hex(fd: jint) -> Result<String, jint> {
    use crate::error::ERR_IO;
    use crate::hash::sha256_file;
    use std::os::unix::io::FromRawFd;
    // SAFETY: `fd` 由 Kotlin 侧 dup 出来，所有权已转移给本函数；
    // File 的 Drop 会在本函数返回（含错误路径）时关闭这份副本。
    let mut file = unsafe { std::fs::File::from_raw_fd(fd) };
    sha256_file(&mut file).map_err(|_| ERR_IO)
}

#[cfg(not(target_family = "unix"))]
fn sha256_fd_to_hex(fd: jint) -> Result<String, jint> {
    let _ = fd;
    Err(crate::error::ERR_UNSUPPORTED)
}

/// `nativeAbiVersion(): Int` —— 返回本原生库的 ABI 版本。
///
/// Kotlin 在 `System.loadLibrary` 之后立即比对，不一致就拒绝继续使用。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeAbiVersion(
    _env: JNIEnv,
    _this: JObject,
) -> jint {
    crate::ABI_VERSION as jint
}

/// `nativeSha256Fd(fd: Int, out: ByteArray): Int`
///
/// 对 Kotlin 传入的 **已 dup 的** 只读 fd 做流式 SHA-256。
/// 返回写入 `out` 的字节数（64），失败返回负错误码（不抛异常跨 JNI）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeSha256Fd(
    mut env: JNIEnv,
    _this: JObject,
    fd: jint,
    out: JByteArray,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if fd < 0 {
            return ERR_INVALID_ARG;
        }
        match sha256_fd_to_hex(fd) {
            Ok(hex) => write_hex(&mut env, &out, &hex),
            Err(code) => code,
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

/// `nativeEcho(text: String): String` —— 仅用于阶段 1 的 JNI 通路测试：
/// 验证 String 参数/返回值与 UTF-8 编码在 Kotlin ↔ Rust 之间往返无损。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeEcho(
    mut env: JNIEnv,
    _this: JObject,
    text: JString,
) -> jstring {    let result = catch_unwind(AssertUnwindSafe(|| {
        let input: String = match env.get_string(&text) {
            Ok(s) => s.into(),
            Err(_) => return std::ptr::null_mut(),
        };
        match env.new_string(&input) {
            Ok(s) => s.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// 供 Kotlin/测试查询：当前版本的描述串（编译期常量）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeVersion(
    env: JNIEnv,
    _this: JObject,
) -> jstring {
    match env.new_string(crate::VERSION) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
