//! 与 Kotlin `DataConverter` 内部 `JsonParser` / `JsonWriter` **字节级一致**的
//! JSON 解析与序列化。
//!
//! ## 为什么必须自己写而不是用 serde_json
//!
//! 阶段 2 的目标是「把现有实现换成流式，输出语义完全不变」。Kotlin 的 `JsonWriter`
//! 有自己固定的排版规则（两空格缩进、`": "` 冒号后带空格、转义只处理
//! `" \ \n \r \t` 与 `< 0x20` 的 `\u00xx` 小写）。换成 serde_json 的输出会与旧
//! 实现产生字节差异，差分测试会失败 —— 用户已经保存的转换结果必须保持一致。
//!
//! 语义对齐点（逐条对照 `DataConverter.kt`）：
//! - 对象保持输入顺序（`LinkedHashMap`）；**重复 key 覆盖值但保留首次出现位置**。
//! - 数字保留原始字面量（`1.50` 不会变成 `1.5`，`1e3` 不会变成 `1000`）。
//! - 字符串转义规范化：`\/` → `/`，`\u0041` → `A`，未知转义报错。
//! - 解析时不要求输入到末尾恰好结束（Kotlin `parse()` 读完值就返回）。
//! - 排版：pretty 空对象 `{}`、空数组 `[]` 不换行；非空时每个元素独占一行缩进。

/// JSON 值。对象用 `Vec<(String, JsonValue)>` 保持插入顺序。
#[derive(Debug, Clone, PartialEq)]
pub enum JsonValue {
    Null,
    Bool(bool),
    /// 保留原始字面量（不转成 f64，避免精度与格式变化）。
    Num(String),
    Str(String),
    Arr(Vec<JsonValue>),
    Obj(Vec<(String, JsonValue)>),
}

/// 嵌套深度上限：防止恶意/损坏输入把解析器栈打爆（Kotlin 侧递归下降同理有栈上限）。
const MAX_DEPTH: usize = 512;

/// 解析失败。错误位置只用于 Rust 单元测试，不跨 JNI 传递。
#[derive(Debug, PartialEq, Eq)]
pub struct JsonError;

type Result<T> = std::result::Result<T, JsonError>;

/// 解析一个 JSON 值（允许前后有空白；忽略值之后的尾随内容，与 Kotlin 一致）。
pub fn parse_json(src: &str) -> Result<JsonValue> {
    let mut p = Parser { s: src, pos: 0 };
    p.skip_ws();
    let v = p.value(0)?;
    Ok(v)
}

struct Parser<'a> {
    s: &'a str,
    pos: usize,
}

impl<'a> Parser<'a> {
    fn peek(&self) -> Option<char> {
        self.s[self.pos..].chars().next()
    }

    fn bump(&mut self) -> Option<char> {
        let c = self.peek()?;
        self.pos += c.len_utf8();
        Some(c)
    }

    fn skip_ws(&mut self) {
        while let Some(c) = self.peek() {
            if c.is_whitespace() {
                self.pos += c.len_utf8();
            } else {
                break;
            }
        }
    }

    fn expect(&mut self, word: &str) -> Result<()> {
        if self.s[self.pos..].starts_with(word) {
            self.pos += word.len();
            Ok(())
        } else {
            Err(JsonError)
        }
    }

    fn value(&mut self, depth: usize) -> Result<JsonValue> {
        if depth > MAX_DEPTH {
            return Err(JsonError);
        }
        self.skip_ws();
        match self.peek().ok_or(JsonError)? {
            '{' => self.object(depth),
            '[' => self.array(depth),
            '"' => Ok(JsonValue::Str(self.string()?)),
            't' => {
                self.expect("true")?;
                Ok(JsonValue::Bool(true))
            }
            'f' => {
                self.expect("false")?;
                Ok(JsonValue::Bool(false))
            }
            'n' => {
                self.expect("null")?;
                Ok(JsonValue::Null)
            }
            _ => self.number(),
        }
    }

    fn object(&mut self, depth: usize) -> Result<JsonValue> {
        self.bump(); // {
        let mut entries: Vec<(String, JsonValue)> = Vec::new();
        self.skip_ws();
        if self.peek() == Some('}') {
            self.bump();
            return Ok(JsonValue::Obj(entries));
        }
        loop {
            self.skip_ws();
            let key = self.string()?;
            self.skip_ws();
            if self.peek() != Some(':') {
                return Err(JsonError);
            }
            self.bump();
            let val = self.value(depth + 1)?;
            // LinkedHashMap 语义：重复 key 覆盖值、保留首次位置
            if let Some(slot) = entries.iter_mut().find(|(k, _)| *k == key) {
                slot.1 = val;
            } else {
                entries.push((key, val));
            }
            self.skip_ws();
            match self.peek() {
                Some(',') => {
                    self.bump();
                }
                Some('}') => {
                    self.bump();
                    break;
                }
                _ => return Err(JsonError),
            }
        }
        Ok(JsonValue::Obj(entries))
    }

    fn array(&mut self, depth: usize) -> Result<JsonValue> {
        self.bump(); // [
        let mut items: Vec<JsonValue> = Vec::new();
        self.skip_ws();
        if self.peek() == Some(']') {
            self.bump();
            return Ok(JsonValue::Arr(items));
        }
        loop {
            items.push(self.value(depth + 1)?);
            self.skip_ws();
            match self.peek() {
                Some(',') => {
                    self.bump();
                }
                Some(']') => {
                    self.bump();
                    break;
                }
                _ => return Err(JsonError),
            }
        }
        Ok(JsonValue::Arr(items))
    }

    /// 字符串：处理 `" \ / b f n r t uXXXX`，其余原样（与 Kotlin 的 `string()` 对齐）。
    fn string(&mut self) -> Result<String> {
        if self.peek() != Some('"') {
            return Err(JsonError);
        }
        self.bump();
        let mut out = String::new();
        loop {
            match self.bump().ok_or(JsonError)? {
                '"' => return Ok(out),
                '\\' => {
                    let e = self.bump().ok_or(JsonError)?;
                    match e {
                        '"' => out.push('"'),
                        '\\' => out.push('\\'),
                        '/' => out.push('/'),
                        'b' => out.push('\u{08}'),
                        'f' => out.push('\u{0C}'),
                        'n' => out.push('\n'),
                        'r' => out.push('\r'),
                        't' => out.push('\t'),
                        'u' => {
                            let code = self.hex4()?;
                            // 代理对：高位后紧跟 \u 低位时合并为一个字符
                            if (0xD800..=0xDBFF).contains(&code) {
                                if self.peek() != Some('\\') {
                                    return Err(JsonError);
                                }
                                self.bump();
                                if self.bump() != Some('u') {
                                    return Err(JsonError);
                                }
                                let low = self.hex4()?;
                                if !(0xDC00..=0xDFFF).contains(&low) {
                                    return Err(JsonError);
                                }
                                let cp =
                                    0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
                                out.push(char::from_u32(cp).ok_or(JsonError)?);
                            } else if (0xDC00..=0xDFFF).contains(&code) {
                                return Err(JsonError);
                            } else {
                                out.push(char::from_u32(code).ok_or(JsonError)?);
                            }
                        }
                        _ => return Err(JsonError),
                    }
                }
                c => out.push(c),
            }
        }
    }

    fn hex4(&mut self) -> Result<u32> {
        let mut v: u32 = 0;
        for _ in 0..4 {
            let c = self.bump().ok_or(JsonError)?;
            let d = c.to_digit(16).ok_or(JsonError)?;
            v = (v << 4) | d;
        }
        Ok(v)
    }

    /// 与 Kotlin 相同：连续取 `0-9 + - . e E` 作为字面量，不做数值校验。
    fn number(&mut self) -> Result<JsonValue> {
        let start = self.pos;
        while let Some(c) = self.peek() {
            if c.is_ascii_digit() || matches!(c, '+' | '-' | '.' | 'e' | 'E') {
                self.pos += 1;
            } else {
                break;
            }
        }
        if self.pos == start {
            return Err(JsonError);
        }
        Ok(JsonValue::Num(self.s[start..self.pos].to_string()))
    }
}

/// 把值写成字符串，排版规则与 Kotlin `JsonWriter` 完全一致。
pub fn write_json(v: &JsonValue, pretty: bool) -> String {
    let mut out = String::new();
    emit(&mut out, v, 0, pretty);
    out
}

/// 把值追加写到 `out`（避免为每个元素重新分配）。
pub fn write_json_into(out: &mut String, v: &JsonValue, depth: usize, pretty: bool) {
    emit(out, v, depth, pretty);
}

fn emit(out: &mut String, v: &JsonValue, depth: usize, pretty: bool) {
    match v {
        JsonValue::Null => out.push_str("null"),
        JsonValue::Bool(true) => out.push_str("true"),
        JsonValue::Bool(false) => out.push_str("false"),
        JsonValue::Num(n) => out.push_str(n),
        JsonValue::Str(s) => {
            out.push('"');
            push_escaped(out, s);
            out.push('"');
        }
        JsonValue::Arr(items) => {
            if items.is_empty() {
                out.push_str("[]");
                return;
            }
            out.push('[');
            for (i, item) in items.iter().enumerate() {
                if i > 0 {
                    out.push(',');
                }
                newline(out, depth + 1, pretty);
                emit(out, item, depth + 1, pretty);
            }
            newline(out, depth, pretty);
            out.push(']');
        }
        JsonValue::Obj(entries) => {
            if entries.is_empty() {
                out.push_str("{}");
                return;
            }
            out.push('{');
            for (i, (k, val)) in entries.iter().enumerate() {
                if i > 0 {
                    out.push(',');
                }
                newline(out, depth + 1, pretty);
                out.push('"');
                push_escaped(out, k);
                out.push_str("\":");
                if pretty {
                    out.push(' ');
                }
                emit(out, val, depth + 1, pretty);
            }
            newline(out, depth, pretty);
            out.push('}');
        }
    }
}

fn newline(out: &mut String, depth: usize, pretty: bool) {
    if !pretty {
        return;
    }
    out.push('\n');
    for _ in 0..depth {
        out.push_str("  ");
    }
}

/// 与 Kotlin `JsonWriter.escape` 相同的转义集合（小写 `\u00xx`）。
fn push_escaped(out: &mut String, s: &str) {
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if c < ' ' => {
                out.push_str("\\u");
                out.push_str(&format!("{:04x}", c as u32));
            }
            c => out.push(c),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_and_write_pretty_matches_kotlin_format() {
        let v = parse_json(r#"{"a":1,"b":[1,2,{"c":"x"}]}"#).unwrap();
        assert_eq!(
            write_json(&v, true),
            "{\n  \"a\": 1,\n  \"b\": [\n    1,\n    2,\n    {\n      \"c\": \"x\"\n    }\n  ]\n}"
        );
    }

    #[test]
    fn write_compact() {
        let v = parse_json(r#"{"a":1,"b":[1,2]}"#).unwrap();
        assert_eq!(write_json(&v, false), r#"{"a":1,"b":[1,2]}"#);
    }

    #[test]
    fn empty_containers_stay_inline() {
        let v = parse_json(r#"{"a":{},"b":[]}"#).unwrap();
        assert_eq!(write_json(&v, true), "{\n  \"a\": {},\n  \"b\": []\n}");
    }

    #[test]
    fn numbers_keep_literal() {
        let v = parse_json(r#"[1.50,1e3,-0.0,12345678901234567890]"#).unwrap();
        assert_eq!(write_json(&v, false), "[1.50,1e3,-0.0,12345678901234567890]");
    }

    #[test]
    fn string_escapes_normalized_like_kotlin() {
        let v = parse_json(r#"{"k":"a\/b\u0041\n\t\"q\"\\"}"#).unwrap();
        assert_eq!(write_json(&v, false), "{\"k\":\"a/bA\\n\\t\\\"q\\\"\\\\\"}");
    }

    #[test]
    fn surrogate_pair_decoded() {
        let v = parse_json("\"\\uD83D\\uDE00\"").unwrap();
        assert_eq!(v, JsonValue::Str("😀".to_string()));
    }

    #[test]
    fn duplicate_key_last_value_first_position() {
        let v = parse_json(r#"{"a":1,"b":2,"a":3}"#).unwrap();
        assert_eq!(write_json(&v, false), r#"{"a":3,"b":2}"#);
    }

    #[test]
    fn leading_whitespace_and_trailing_garbage_ignored() {
        let v = parse_json("  {\"a\":1} trailing").unwrap();
        assert_eq!(write_json(&v, false), r#"{"a":1}"#);
    }

    #[test]
    fn rejects_invalid_json() {
        for s in ["", "{", "{a:1}", "{\"a\":}", "[1,]", "\"unterminated", "\"\\q\"", "nul"] {
            assert!(parse_json(s).is_err(), "should reject: {s}");
        }
    }

    #[test]
    fn deep_nesting_is_bounded() {
        let deep = "[".repeat(600) + &"]".repeat(600);
        assert!(parse_json(&deep).is_err());
    }
}
