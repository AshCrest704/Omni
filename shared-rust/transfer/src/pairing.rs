//! 配对载荷：二维码 / 手动输入用的短字符串编解码。
//!
//! ## 设计
//!
//! 二维码里不能塞太多东西（密度过高会扫不出来），也不该塞整个证书。
//! 只放**建立连接所需的最小信息**：
//!
//! ```text
//! omni://pair?v=1&h=<host>&p=<port>&f=<sha256指纹>&n=<设备名>
//! ```
//!
//! 指纹是 64 位 hex；设备名经过百分号编码（可能含中文/空格）。
//! 对端扫到后直接用这四项发起连接 + 钉扎校验，**不需要任何在线服务**。
//!
//! ## 安全说明
//!
//! 二维码本身就是「带外信道」：看到二维码 = 确认了对方身份。
//! 因此不需要额外的短认证码；指纹由二维码传递，连接时强制比对。

use serde::{Deserialize, Serialize};

use crate::{Result, TransferError};

/// 配对载荷版本。
const PAIR_VERSION: u32 = 1;

/// URL scheme。
const SCHEME: &str = "omni://pair";

/// 一份配对信息。
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PairPayload {
    /// 对端地址（IPv4 / IPv6 / 主机名）。
    pub host: String,
    /// 对端监听端口。
    pub port: u16,
    /// 对端证书 SHA-256 指纹（64 位小写 hex）。
    pub fingerprint: String,
    /// 对端显示名（可空）。
    pub device_name: String,
}

impl PairPayload {
    pub fn new(host: &str, port: u16, fingerprint: &str, device_name: &str) -> Self {
        Self {
            host: host.to_string(),
            port,
            fingerprint: fingerprint.to_ascii_lowercase(),
            device_name: device_name.to_string(),
        }
    }

    /// 编码成二维码 / 文本分享用的字符串。
    pub fn encode(&self) -> String {
        format!(
            "{SCHEME}?v={PAIR_VERSION}&h={}&p={}&f={}&n={}",
            percent_encode(&self.host),
            self.port,
            self.fingerprint,
            percent_encode(&self.device_name),
        )
    }

    /// 从字符串解析；非法时返回可读原因。
    pub fn decode(text: &str) -> Result<Self> {
        let text = text.trim();
        let rest = text
            .strip_prefix(SCHEME)
            .ok_or_else(|| TransferError::Protocol("不是 Omni 配对码（缺少 omni://pair 前缀）".into()))?;
        let rest = rest
            .strip_prefix('?')
            .ok_or_else(|| TransferError::Protocol("配对码缺少查询段".into()))?;

        let mut host = None;
        let mut port = None;
        let mut fingerprint = None;
        let mut device_name = String::new();
        let mut version = None;

        for pair in rest.split('&') {
            let (k, v) = pair
                .split_once('=')
                .ok_or_else(|| TransferError::Protocol(format!("配对码字段非法：{pair}")))?;
            match k {
                "v" => version = Some(v.parse::<u32>().map_err(|_| {
                    TransferError::Protocol("配对码版本号非法".into())
                })?),
                "h" => host = Some(percent_decode(v)?),
                "p" => {
                    port = Some(
                        v.parse::<u16>()
                            .map_err(|_| TransferError::Protocol("配对码端口非法".into()))?,
                    )
                }
                "f" => fingerprint = Some(v.to_ascii_lowercase()),
                "n" => device_name = percent_decode(v)?,
                // 未知字段忽略：便于将来扩展而不破坏旧版本
                _ => {}
            }
        }

        let version = version.ok_or_else(|| TransferError::Protocol("配对码缺少版本".into()))?;
        if version != PAIR_VERSION {
            return Err(TransferError::Protocol(format!(
                "配对码版本不支持：{version}（本端 {PAIR_VERSION}）"
            )));
        }
        let host = host.ok_or_else(|| TransferError::Protocol("配对码缺少地址".into()))?;
        if host.is_empty() {
            return Err(TransferError::Protocol("配对码地址为空".into()));
        }
        let port = port.ok_or_else(|| TransferError::Protocol("配对码缺少端口".into()))?;
        let fingerprint = fingerprint.ok_or_else(|| TransferError::Protocol("配对码缺少指纹".into()))?;
        validate_fingerprint(&fingerprint)?;

        Ok(Self { host, port, fingerprint, device_name })
    }
}

/// 校验指纹是 64 位小写 hex。
pub fn validate_fingerprint(fp: &str) -> Result<()> {
    if fp.len() != 64 {
        return Err(TransferError::Protocol(format!(
            "指纹长度应为 64，实际 {}",
            fp.len()
        )));
    }
    if !fp.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(TransferError::Protocol("指纹含非十六进制字符".into()));
    }
    Ok(())
}

fn percent_encode(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for b in s.as_bytes() {
        let c = *b as char;
        if c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.' | '~') {
            out.push(c);
        } else {
            out.push('%');
            out.push_str(&format!("{b:02X}"));
        }
    }
    out
}

fn percent_decode(s: &str) -> Result<String> {
    let bytes = s.as_bytes();
    let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return Err(TransferError::Protocol("配对码百分号编码不完整".into()));
            }
            let hex = std::str::from_utf8(&bytes[i + 1..i + 3])
                .map_err(|_| TransferError::Protocol("配对码百分号编码非法".into()))?;
            let v = u8::from_str_radix(hex, 16)
                .map_err(|_| TransferError::Protocol("配对码百分号编码非法".into()))?;
            out.push(v);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).map_err(|_| TransferError::Protocol("配对码不是合法 UTF-8".into()))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fp() -> String {
        "a".repeat(64)
    }

    #[test]
    fn encode_decode_roundtrip_ascii() {
        let p = PairPayload::new("192.168.1.20", 47811, &fp(), "My PC");
        let s = p.encode();
        assert!(s.starts_with("omni://pair?v=1&h=192.168.1.20&p=47811&f="));
        assert_eq!(PairPayload::decode(&s).unwrap(), p);
    }

    #[test]
    fn encode_decode_roundtrip_unicode_name() {
        let p = PairPayload::new("fe80::1", 47811, &fp(), "我的电脑 A");
        let s = p.encode();
        // 含中文必须被百分号编码，二维码里不出现裸非 ASCII
        assert!(!s.contains("我的"));
        assert_eq!(PairPayload::decode(&s).unwrap(), p);
    }

    #[test]
    fn decode_rejects_foreign_scheme() {
        assert!(PairPayload::decode("https://example.com").is_err());
    }

    #[test]
    fn decode_rejects_bad_version() {
        let s = format!("omni://pair?v=99&h=1.2.3.4&p=1&f={}", fp());
        assert!(PairPayload::decode(&s).is_err());
    }

    #[test]
    fn decode_rejects_short_fingerprint() {
        let s = "omni://pair?v=1&h=1.2.3.4&p=1&f=abc".to_string();
        assert!(PairPayload::decode(&s).is_err());
    }

    #[test]
    fn decode_rejects_bad_port() {
        let s = format!("omni://pair?v=1&h=1.2.3.4&p=99999&f={}", fp());
        assert!(PairPayload::decode(&s).is_err());
    }

    #[test]
    fn fingerprint_validation() {
        assert!(validate_fingerprint(&fp()).is_ok());
        assert!(validate_fingerprint("A".repeat(64).as_str()).is_ok());
        assert!(validate_fingerprint("").is_err());
        assert!(validate_fingerprint(&"z".repeat(64)).is_err());
    }
}
