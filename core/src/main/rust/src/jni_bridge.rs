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
use jni::sys::{jboolean, jint, jstring};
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

/// Unix：从 fd 构造 BufReader 并流式转换。非 Unix 返回不支持。
#[cfg(target_family = "unix")]
fn convert_fd_to_fd(in_fd: jint, out_fd: jint, pretty: bool, to_json: bool) -> Result<jint, i32> {
    use std::os::unix::io::FromRawFd;
    // SAFETY: 两个 fd 都是 Kotlin 侧 dup 出来、所有权已转移给 Rust 的副本；
    // 下面的 File 在作用域结束时关闭它们（与 hash 路径同一约定）。
    let in_file = unsafe { std::fs::File::from_raw_fd(in_fd) };
    let out_file = unsafe { std::fs::File::from_raw_fd(out_fd) };
    let reader = std::io::BufReader::with_capacity(64 * 1024, in_file);
    let writer = std::io::BufWriter::with_capacity(64 * 1024, out_file);

    let result = if to_json {
        crate::data::jsonl_to_json(reader, writer, pretty)
    } else {
        crate::data::json_array_to_jsonl(reader, writer)
    };
    match result {
        Ok(count) => Ok(count as jint),
        Err(e) => Err(e.code()),
    }
}

#[cfg(not(target_family = "unix"))]
fn convert_fd_to_fd(_in_fd: jint, _out_fd: jint, _pretty: bool, _to_json: bool) -> Result<jint, i32> {
    Err(crate::error::ERR_UNSUPPORTED)
}

/// `nativeConvertData(inFd: Int, outFd: Int, toJson: Boolean, pretty: Boolean): Int`
///
/// 流式数据格式转换，读写都走文件描述符：
/// - `toJson = true`：JSONL/NDJSON → JSON 数组
/// - `toJson = false`：JSON 数组 → JSONL
///
/// 返回写入的记录数（>=0），失败返回负错误码：
/// `ERR_INVALID_ARG`(-1)、`ERR_IO`(-2)、`ERR_INTERNAL`(-4)、
/// `ERR_UNSUPPORTED`(-5)、`-6` 输入非法（JSON 语法/行超长）。
///
/// 两个 fd 的所有权都转移给 Rust 并在返回前关闭；Kotlin 侧只需关闭自己的原 fd。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeConvertData(
    _env: JNIEnv,
    _this: JObject,
    in_fd: jint,
    out_fd: jint,
    to_json: jboolean,
    pretty: jboolean,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if in_fd < 0 || out_fd < 0 {
            return ERR_INVALID_ARG;
        }
        match convert_fd_to_fd(in_fd, out_fd, pretty != 0, to_json != 0) {
            Ok(n) => n,
            Err(code) => code,
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

// ---------------------------------------------------------------------- 压缩包

/// 从 Java String 取 UTF-8 路径；null/非法返回 None。
fn jstring_to_path(env: &mut JNIEnv, s: &JString) -> Option<std::path::PathBuf> {
    let text: String = env.get_string(s).ok()?.into();
    Some(std::path::PathBuf::from(text))
}

/// `nativeExtractZip(zipPath: String, targetDir: String): Int`
///
/// 流式解压 ZIP 到目录，返回解出的文件数；失败返回负错误码：
/// `ERR_INVALID_ARG`(-1)、`ERR_IO`(-2)、`ERR_INTERNAL`(-4)、
/// `-7` 路径不安全（zip-slip/绝对路径）、`-8` 超出上限、`-9` 归档损坏。
///
/// 安全约束与 Kotlin 实现一致且实时执行，见 `archive` 模块文档。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeExtractZip(
    mut env: JNIEnv,
    _this: JObject,
    zip_path: JString,
    target_dir: JString,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let Some(zip) = jstring_to_path(&mut env, &zip_path) else {
            return ERR_INVALID_ARG;
        };
        let Some(dir) = jstring_to_path(&mut env, &target_dir) else {
            return ERR_INVALID_ARG;
        };
        match crate::archive::extract_zip(&zip, &dir) {
            Ok(n) => n as jint,
            Err(e) => e.code(),
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

/// `nativePackZip(sourceDir: String, outputZip: String): Int`
///
/// 把目录打包成 ZIP，返回条目数；错误码同 `nativeExtractZip`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativePackZip(
    mut env: JNIEnv,
    _this: JObject,
    source_dir: JString,
    output_zip: JString,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let Some(src) = jstring_to_path(&mut env, &source_dir) else {
            return ERR_INVALID_ARG;
        };
        let Some(out) = jstring_to_path(&mut env, &output_zip) else {
            return ERR_INVALID_ARG;
        };
        match crate::archive::pack_zip(&src, &out) {
            Ok(n) => n as jint,
            Err(e) => e.code(),
        }
    }));
    result.unwrap_or(ERR_INTERNAL)
}

// ---------------------------------------------------------------------- 字幕

/// `nativeConvertSubtitle(text: String, from: String, to: String): String`
///
/// 字幕格式转换。成功返回转换后的全文；失败返回 null（Kotlin 侧回退 Kotlin 实现）。
///
/// 用 String 而不是 fd：字幕是纯文本、体积小（典型 < 5 MB），
/// 走 JNI 字符串比多一次文件系统往返更直接。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ashcrest_omni_core_common_native_OmniNative_nativeConvertSubtitle(
    mut env: JNIEnv,
    _this: JObject,
    text: JString,
    from: JString,
    to: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let Ok(text): Result<String, _> = env.get_string(&text).map(|s| s.into()) else {
            return std::ptr::null_mut();
        };
        let Ok(from): Result<String, _> = env.get_string(&from).map(|s| s.into()) else {
            return std::ptr::null_mut();
        };
        let Ok(to): Result<String, _> = env.get_string(&to).map(|s| s.into()) else {
            return std::ptr::null_mut();
        };
        match crate::subtitle::convert(&text, &from, &to) {
            Ok(out) => match env.new_string(out) {
                Ok(s) => s.into_raw(),
                Err(_) => std::ptr::null_mut(),
            },
            Err(_) => std::ptr::null_mut(),
        }
    }));
    result.unwrap_or(std::ptr::null_mut())
}