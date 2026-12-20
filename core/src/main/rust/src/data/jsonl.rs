//! JSONL / NDJSON 流式转换（与 Kotlin `DataConverter` 输出字节级一致）。
//!
//! ## 流式语义
//!
//! - **JSONL → JSON**：逐行读取，每行用 [`super::json::parse_json`] 解析后按
//!   Kotlin `JsonWriter(pretty=true)` 的排版写进输出流。内存只保留「单行」。
//! - **JSON 数组 → JSONL**：用一个字节级扫描器切出顶层数组的元素边界，
//!   每个元素解析后按 `pretty=false` 紧凑写出一行。内存只保留「单个元素」。
//! - 顶层不是数组时（如单个对象），退化为「整个值紧凑写一行」—— 与 Kotlin
//!   `(node as? Node.Arr)?.items ?: listOf(node)` 一致。
//!
//! ## 与 Kotlin 一致的行为细节
//!
//! - 输入开头的 UTF-8 BOM 被剥掉（Kotlin `convert` 的 `removePrefix("\uFEFF")`）。
//! - JSONL 的空行/纯空白行被跳过。
//! - 顶层值之后的尾随内容被忽略（Kotlin `JsonParser.parse()` 读完值即返回）。
//! - 非法输入返回 [`DataError::InvalidJson`]；Kotlin 侧捕获后回退旧实现，
//!   因此用户看到的仍是原来的中文错误文案。

use super::json::{parse_json, write_json_into, JsonValue};
use std::io::{BufRead, BufWriter, Write};

/// 单行最大字节数。超过视为非法输入（防止单行超长把内存打爆）。
pub const MAX_LINE_BYTES: usize = 32 * 1024 * 1024;

/// 流式处理错误。
#[derive(Debug, PartialEq, Eq)]
pub enum DataError {
    /// 第 `line` 行（1 起）不是合法 JSON；0 表示非行式输入（JSON 数组解析）。
    InvalidJson { line: usize },
    /// 第 `line` 行超过 [`MAX_LINE_BYTES`]。
    LineTooLong { line: usize },
    /// 读写 IO 失败。
    Io,
}

impl DataError {
    /// 转成与 Kotlin `OmniNative.Error` 对应的错误码。
    pub fn code(&self) -> i32 {
        match self {
            DataError::InvalidJson { .. } | DataError::LineTooLong { .. } => -6,
            DataError::Io => -2,
        }
    }
}

/// 去掉字符串开头的 UTF-8 BOM（`\u{FEFF}`）。
fn strip_bom(s: &str) -> &str {
    s.strip_prefix('\u{FEFF}').unwrap_or(s)
}

/// `JSONL → JSON 数组`的流式转换。
///
/// 无论记录多少，内存占用只与**单行**大小同阶。
pub fn jsonl_to_json<R: BufRead, W: Write>(
    mut reader: R,
    writer: W,
    pretty: bool,
) -> Result<usize, DataError> {
    let mut out = BufWriter::new(writer);
    let mut line = String::new();
    let mut count = 0usize;
    let mut line_no = 0usize;

    out.write_all(b"[").map_err(|_| DataError::Io)?;

    loop {
        line.clear();
        let read = read_line_limited(&mut reader, &mut line)?;
        if read == 0 {
            break;
        }
        line_no += 1;
        let trimmed = line.trim();
        if line_no == 1 {
            let trimmed = strip_bom(trimmed).trim();
            if trimmed.is_empty() {
                continue;
            }
            emit_record(&mut out, trimmed, pretty, &mut count, line_no)?;
            continue;
        }
        if trimmed.is_empty() {
            continue;
        }
        emit_record(&mut out, trimmed, pretty, &mut count, line_no)?;
    }

    if pretty && count > 0 {
        out.write_all(b"\n").map_err(|_| DataError::Io)?;
    }
    out.write_all(b"]").map_err(|_| DataError::Io)?;
    out.flush().map_err(|_| DataError::Io)?;
    Ok(count)
}

fn emit_record<W: Write>(
    out: &mut W,
    text: &str,
    pretty: bool,
    count: &mut usize,
    line_no: usize,
) -> Result<(), DataError> {
    let value = parse_json(text).map_err(|_| DataError::InvalidJson { line: line_no })?;
    if *count > 0 {
        out.write_all(b",").map_err(|_| DataError::Io)?;
    }
    if pretty {
        out.write_all(b"\n  ").map_err(|_| DataError::Io)?;
        let mut piece = String::new();
        write_json_into(&mut piece, &value, 1, true);
        out.write_all(piece.as_bytes()).map_err(|_| DataError::Io)?;
    } else {
        let mut piece = String::new();
        write_json_into(&mut piece, &value, 0, false);
        out.write_all(piece.as_bytes()).map_err(|_| DataError::Io)?;
    }
    *count += 1;
    Ok(())
}

/// `JSON → JSONL` 的流式转换。
///
/// 顶层是数组时逐元素切分输出（内存与单元素同阶）；否则输出整个值的紧凑一行。
pub fn json_array_to_jsonl<R: BufRead, W: Write>(
    reader: R,
    writer: W,
) -> Result<usize, DataError> {
    let mut scanner = Scanner::new(reader);
    // 跳过前导空白与 BOM
    scanner.skip_ws_and_bom();
    let first = scanner.peek().map_err(|_| DataError::Io)?;
    if first != Some(b'[') {
        // 顶层不是数组：按 Kotlin 语义输出整个值的紧凑表示（忽略尾随内容）
        let value = scanner.parse_remaining_value()?;
        let mut out = BufWriter::new(writer);
        let mut piece = String::new();
        write_json_into(&mut piece, &value, 0, false);
        out.write_all(piece.as_bytes()).map_err(|_| DataError::Io)?;
        out.flush().map_err(|_| DataError::Io)?;
        return Ok(1);
    }

    let mut out = BufWriter::new(writer);
    let mut count = 0usize;
    scanner.advance(1).map_err(|_| DataError::Io)?; // consume '['

    // 与 Kotlin `arr()` 一致：空数组 `[]` 合法；一旦读了元素，`,` 之后必须还有元素
    // （不接受尾逗号 `[1,]`）。`expect_element` 为 false 时允许遇到 `]` 结束。
    let mut expect_element = false;
    loop {
        scanner.skip_ws();
        match scanner.peek().map_err(|_| DataError::Io)? {
            Some(b']') if !expect_element => {
                scanner.advance(1).map_err(|_| DataError::Io)?;
                break;
            }
            None => return Err(DataError::InvalidJson { line: 0 }),
            _ => {}
        }
        let element = scanner.next_element()?;
        let value = parse_json(&element).map_err(|_| DataError::InvalidJson { line: 0 })?;
        if count > 0 {
            out.write_all(b"\n").map_err(|_| DataError::Io)?;
        }
        let mut piece = String::new();
        write_json_into(&mut piece, &value, 0, false);
        out.write_all(piece.as_bytes()).map_err(|_| DataError::Io)?;
        count += 1;
        scanner.compact();

        scanner.skip_ws();
        match scanner.peek().map_err(|_| DataError::Io)? {
            Some(b',') => {
                scanner.advance(1).map_err(|_| DataError::Io)?;
                expect_element = true;
            }
            Some(b']') => {
                scanner.advance(1).map_err(|_| DataError::Io)?;
                break;
            }
            _ => return Err(DataError::InvalidJson { line: 0 }),
        }
    }
    out.flush().map_err(|_| DataError::Io)?;
    Ok(count)
}

/// 字节级扫描器：只用来找 JSON 顶层数组的元素边界，不解析语义。
struct Scanner<R: BufRead> {
    reader: R,
    buf: Vec<u8>,
    pos: usize,
    eof: bool,
}

impl<R: BufRead> Scanner<R> {
    fn new(reader: R) -> Self {
        Self { reader, buf: Vec::new(), pos: 0, eof: false }
    }

    /// 保证 `pos` 之后至少还有 `n` 个字节可读（或到 EOF）。
    ///
    /// **不在读取过程中压缩缓冲区**：`next_element` 会先记下元素起点，若这里把
    /// `pos` 前的前缀丢掉并把 `pos` 归零，那个起点就失效了（曾经因此越界 panic）。
    /// 压缩统一交给 [`Self::compact`]，且只允许在「元素已完整取出」之后调用。
    fn ensure(&mut self, n: usize) -> Result<(), DataError> {
        while self.buf.len() - self.pos < n && !self.eof {
            let chunk = self.reader.fill_buf().map_err(|_| DataError::Io)?;
            if chunk.is_empty() {
                self.eof = true;
                break;
            }
            let len = chunk.len();
            self.buf.extend_from_slice(chunk);
            self.reader.consume(len);
        }
        Ok(())
    }

    /// 丢弃已消费的前缀。只允许在元素边界调用（此时 `pos` 是安全的切点）。
    fn compact(&mut self) {
        if self.pos > 1 << 16 {
            self.buf.drain(..self.pos);
            self.pos = 0;
        }
    }

    fn peek(&mut self) -> Result<Option<u8>, DataError> {
        self.ensure(1)?;
        Ok(self.buf.get(self.pos).copied())
    }

    fn advance(&mut self, n: usize) -> Result<(), DataError> {
        self.ensure(n)?;
        self.pos = (self.pos + n).min(self.buf.len());
        Ok(())
    }

    fn skip_ws(&mut self) {
        loop {
            match self.peek() {
                Ok(Some(b' ' | b'\t' | b'\r' | b'\n')) => {
                    self.pos += 1;
                }
                _ => break,
            }
        }
    }

    fn skip_ws_and_bom(&mut self) {
        self.skip_ws();
        // UTF-8 BOM EF BB BF
        if self.ensure(3).is_ok() && self.buf.len() - self.pos >= 3 {
            if &self.buf[self.pos..self.pos + 3] == [0xEF, 0xBB, 0xBF] {
                self.pos += 3;
            }
        }
        self.skip_ws();
    }

    /// 读一个完整元素（字符串 / 对象 / 数组 / 标量），返回其原文（UTF-8）。
    fn next_element(&mut self) -> Result<String, DataError> {
        let start = self.pos;
        let first = self.peek().map_err(|_| DataError::Io)?.ok_or(DataError::InvalidJson { line: 0 })?;
        match first {
            b'"' => self.skip_string()?,
            b'{' | b'[' => self.skip_nested()?,
            _ => {
                // 标量：读到分隔符（空白、逗号、右方括号）为止
                loop {
                    match self.peek().map_err(|_| DataError::Io)? {
                        Some(b' ' | b'\t' | b'\r' | b'\n' | b',' | b']') | None => break,
                        _ => self.pos += 1,
                    }
                }
            }
        }
        let text = std::str::from_utf8(&self.buf[start..self.pos])
            .map_err(|_| DataError::InvalidJson { line: 0 })?
            .to_string();
        Ok(text)
    }

    /// 跳过字符串字面量（`pos` 在开引号处；结束后指向闭引号之后）。
    fn skip_string(&mut self) -> Result<(), DataError> {
        self.pos += 1; // opening quote
        loop {
            match self.peek().map_err(|_| DataError::Io)? {
                None => return Err(DataError::InvalidJson { line: 0 }),
                Some(b'\\') => {
                    self.advance(2).map_err(|_| DataError::Io)?;
                }
                Some(b'"') => {
                    self.advance(1).map_err(|_| DataError::Io)?;
                    return Ok(());
                }
                Some(_) => {
                    self.pos += 1;
                }
            }
        }
    }

    /// 跳过对象/数组（含内部字符串），`pos` 指向开括号；结束后指向对应的闭括号之后。
    fn skip_nested(&mut self) -> Result<(), DataError> {
        let mut depth = 0i32;
        loop {
            match self.peek().map_err(|_| DataError::Io)? {
                None => return Err(DataError::InvalidJson { line: 0 }),
                Some(b'"') => {
                    self.skip_string()?;
                }
                Some(b'{') | Some(b'[') => {
                    depth += 1;
                    self.pos += 1;
                }
                Some(b'}') | Some(b']') => {
                    depth -= 1;
                    self.pos += 1;
                    if depth == 0 {
                        return Ok(());
                    }
                    if depth < 0 {
                        return Err(DataError::InvalidJson { line: 0 });
                    }
                }
                Some(_) => self.pos += 1,
            }
        }
    }

    /// 顶层不是数组时：把剩余的整个值读出来解析（忽略值之后的尾随内容，与 Kotlin 一致）。
    fn parse_remaining_value(&mut self) -> Result<JsonValue, DataError> {
        // 退化为「读完全部剩余输入」：这是非数组输入，通常很小；且走不到流式收益。
        let mut rest = std::mem::take(&mut self.buf);
        let mut tail = Vec::new();
        self.reader.read_to_end(&mut tail).map_err(|_| DataError::Io)?;
        rest.extend_from_slice(&tail);
        let text = std::str::from_utf8(&rest).map_err(|_| DataError::InvalidJson { line: 0 })?;
        parse_json(text).map_err(|_| DataError::InvalidJson { line: 0 })
    }
}

/// 读取一行（不含结尾换行符），超过 [`MAX_LINE_BYTES`] 报错。
fn read_line_limited<R: BufRead>(reader: &mut R, out: &mut String) -> Result<usize, DataError> {
    let mut total = 0usize;
    loop {
        let available = reader.fill_buf().map_err(|_| DataError::Io)?;
        if available.is_empty() {
            return Ok(total);
        }
        let (take, has_newline) = match available.iter().position(|&b| b == b'\n') {
            Some(p) => (p + 1, true),
            None => (available.len(), false),
        };
        if total + take > MAX_LINE_BYTES {
            return Err(DataError::LineTooLong { line: 0 });
        }
        let piece = std::str::from_utf8(&available[..take])
            .map_err(|_| DataError::InvalidJson { line: 0 })?;
        out.push_str(piece);
        reader.consume(take);
        total += take;
        if has_newline {
            return Ok(total);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn jsonl_to_string(input: &str, pretty: bool) -> Result<(String, usize), DataError> {
        let mut out = Vec::new();
        let n = jsonl_to_json(Cursor::new(input.as_bytes()), &mut out, pretty)?;
        Ok((String::from_utf8(out).unwrap(), n))
    }

    fn json_to_jsonl(input: &str) -> Result<(String, usize), DataError> {
        let mut out = Vec::new();
        let n = json_array_to_jsonl(Cursor::new(input.as_bytes()), &mut out)?;
        Ok((String::from_utf8(out).unwrap(), n))
    }

    // ---------------- JSONL -> JSON（与 Kotlin JsonWriter(pretty=true) 对齐） ----------------

    #[test]
    fn jsonl_to_json_pretty() {
        let (out, n) = jsonl_to_string("{\"a\":1}\n{\"b\":2}", true).unwrap();
        assert_eq!(n, 2);
        assert_eq!(out, "[\n  {\n    \"a\": 1\n  },\n  {\n    \"b\": 2\n  }\n]");
    }

    #[test]
    fn jsonl_to_json_compact() {
        let (out, n) = jsonl_to_string("{\"a\":1}\n{\"b\":2}", false).unwrap();
        assert_eq!(n, 2);
        assert_eq!(out, "[{\"a\":1},{\"b\":2}]");
    }

    #[test]
    fn jsonl_skips_blank_lines_and_bom() {
        let (out, n) = jsonl_to_string("\u{FEFF}\n{\"a\":1}\n\n   \n{\"b\":2}\n", true).unwrap();
        assert_eq!(n, 2);
        assert!(out.starts_with("[\n  {"));
    }

    #[test]
    fn jsonl_empty_input_is_empty_array() {
        let (out, n) = jsonl_to_string("", true).unwrap();
        assert_eq!(n, 0);
        assert_eq!(out, "[]");
    }

    #[test]
    fn jsonl_rejects_invalid_line() {
        let err = jsonl_to_string("{\"a\":1}\n{ not json }\n", false).unwrap_err();
        assert_eq!(err, DataError::InvalidJson { line: 2 });
    }

    #[test]
    fn jsonl_normalizes_like_kotlin_writer() {
        // Kotlin 会重新排版数字与转义：`1.50` 保留字面量；`\/` 规范化为 `/`
        let (out, n) = jsonl_to_string("{\"p\":\"a\\/b\",\"n\":1.50}", false).unwrap();
        assert_eq!(n, 1);
        assert_eq!(out, "[{\"p\":\"a/b\",\"n\":1.50}]");
    }

    // ---------------- JSON -> JSONL ----------------

    #[test]
    fn json_to_jsonl_compact_elements() {
        let (out, n) = json_to_jsonl("[ {\"a\": 1}, {\"b\": [1, 2]} ]").unwrap();
        assert_eq!(n, 2);
        assert_eq!(out, "{\"a\":1}\n{\"b\":[1,2]}");
    }

    #[test]
    fn json_to_jsonl_scalars() {
        let (out, n) = json_to_jsonl("[1, \"two\", true, null]").unwrap();
        assert_eq!(n, 4);
        assert_eq!(out, "1\n\"two\"\ntrue\nnull");
    }

    #[test]
    fn json_to_jsonl_empty_array_is_empty_output() {
        let (out, n) = json_to_jsonl("[]").unwrap();
        assert_eq!(n, 0);
        assert_eq!(out, "");
    }

    #[test]
    fn json_to_jsonl_single_object_is_one_line() {
        let (out, n) = json_to_jsonl("{\"a\": 1}").unwrap();
        assert_eq!(n, 1);
        assert_eq!(out, "{\"a\":1}");
    }

    #[test]
    fn json_to_jsonl_handles_strings_with_brackets_and_escapes() {
        let (out, n) = json_to_jsonl(r#"["a]b", "c,d", "e\"f", "g\\"]"#).unwrap();
        assert_eq!(n, 4);
        assert_eq!(out, "\"a]b\"\n\"c,d\"\n\"e\\\"f\"\n\"g\\\\\"");
    }

    #[test]
    fn json_to_jsonl_rejects_non_array_garbage() {
        assert!(json_to_jsonl("[1,]").is_err());
        assert!(json_to_jsonl("[1 2]").is_err());
        assert!(json_to_jsonl("{").is_err());
    }

    #[test]
    fn json_to_jsonl_ignores_trailing_content_like_kotlin() {
        let (out, _) = json_to_jsonl("[1,2] trailing").unwrap();
        assert_eq!(out, "1\n2");
    }

    #[test]
    fn json_to_jsonl_large_input_exercises_buffer_compaction() {
        // 超过 64 KiB 压缩阈值：验证 compact() 在元素边界重置缓冲后索引仍正确
        let mut input = String::from("[");
        for i in 0..5_000 {
            if i > 0 {
                input.push(',');
            }
            input.push_str("{\"id\":");
            input.push_str(&i.to_string());
            input.push_str(",\"name\":\"item-");
            input.push_str(&i.to_string());
            input.push_str("\"}");
        }
        input.push(']');

        let reader = std::io::BufReader::with_capacity(4096, Cursor::new(input.into_bytes()));
        let mut out = Vec::new();
        let n = json_array_to_jsonl(reader, &mut out).unwrap();
        assert_eq!(n, 5_000);
        let text = String::from_utf8(out).unwrap();
        assert_eq!(text.lines().count(), 5_000);
        assert!(text.starts_with("{\"id\":0,\"name\":\"item-0\"}"));
        assert!(text.ends_with("{\"id\":4999,\"name\":\"item-4999\"}"));
    }

    #[test]
    fn json_to_jsonl_streams_across_small_chunks() {
        // 用 1 字节 BufReader 模拟极小块读取，验证跨块扫描正确
        let input = b"[{\"a\":1},{\"b\":\"x]y\"},[1,2]]";
        let reader = std::io::BufReader::with_capacity(1, Cursor::new(input.to_vec()));
        let mut out = Vec::new();
        let n = json_array_to_jsonl(reader, &mut out).unwrap();
        assert_eq!(n, 3);
        assert_eq!(
            String::from_utf8(out).unwrap(),
            "{\"a\":1}\n{\"b\":\"x]y\"}\n[1,2]"
        );
    }
}
