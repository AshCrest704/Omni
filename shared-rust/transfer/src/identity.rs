//! 设备身份：自签证书 + 指纹。
//!
//! ## 设计
//!
//! - 每个设备首次启动时生成一对长期身份密钥（ECDSA P-256，rcgen 默认），
//!   并用它签一张自签证书（SAN 含 `omni-device`）。
//! - 设备身份用**证书 DER 的 SHA-256 指纹**表示（64 位小写 hex）。
//! - 配对时双方交换并确认指纹；之后连接用指纹做 TLS 证书钉扎（见 [`crate::tls`]）。
//!
//! ## 安全边界
//!
//! 私钥只在本地内存/文件中；本模块不打印、不序列化到协议消息里。
//! `Identity::Debug` 刻意不暴露私钥。

use rcgen::{generate_simple_self_signed, CertifiedKey};
use sha2::{Digest, Sha256};

use crate::{Result, TransferError};

/// 一台设备的长期身份。
pub struct Identity {
    /// 证书 DER。
    pub cert_der: Vec<u8>,
    /// 证书 PEM（用于配置 rustls 服务端）。
    pub cert_pem: String,
    /// 私钥 PEM（PKCS#8）。
    pub key_pem: String,
    /// 证书 DER 的 SHA-256 指纹（小写 hex）。
    pub fingerprint: String,
}

impl std::fmt::Debug for Identity {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Identity")
            .field("fingerprint", &self.fingerprint)
            .field("cert_der_len", &self.cert_der.len())
            .finish()
    }
}

impl Identity {
    /// 生成一份新的设备身份（自签证书）。
    pub fn generate() -> Result<Self> {
        let CertifiedKey { cert, signing_key } = generate_simple_self_signed(vec![
            "omni-device".to_string(),
        ])
        .map_err(|e| TransferError::Identity(format!("生成自签证书失败：{e}")))?;

        let cert_der = cert.der().to_vec();
        let cert_pem = cert.pem();
        let key_pem = signing_key.serialize_pem();
        let fingerprint = sha256_hex(&cert_der);
        Ok(Self { cert_der, cert_pem, key_pem, fingerprint })
    }

    /// 证书指纹（小写 hex）。
    pub fn fingerprint(&self) -> &str {
        &self.fingerprint
    }
}

/// 计算字节的 SHA-256 小写 hex。
pub fn sha256_hex(data: &[u8]) -> String {
    let mut h = Sha256::new();
    h.update(data);
    hex::encode(h.finalize())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generate_identity_has_stable_fingerprint() {
        let id = Identity::generate().unwrap();
        assert_eq!(id.fingerprint.len(), 64);
        assert!(id.fingerprint.chars().all(|c| c.is_ascii_hexdigit()));
        // 指纹必须等于证书 DER 的 SHA-256
        assert_eq!(id.fingerprint, sha256_hex(&id.cert_der));
        assert!(id.cert_pem.contains("BEGIN CERTIFICATE"));
        assert!(id.key_pem.contains("BEGIN PRIVATE KEY"));
    }

    #[test]
    fn two_identities_differ() {
        let a = Identity::generate().unwrap();
        let b = Identity::generate().unwrap();
        assert_ne!(a.fingerprint, b.fingerprint);
    }

    #[test]
    fn debug_does_not_leak_private_key() {
        let id = Identity::generate().unwrap();
        let s = format!("{id:?}");
        assert!(!s.contains("PRIVATE KEY"));
    }
}
