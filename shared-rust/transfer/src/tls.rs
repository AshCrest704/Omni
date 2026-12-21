//! TLS 配置：服务端用自签证书；客户端**按指纹钉扎**校验服务端证书。
//!
//! ## 为什么不用系统 CA 校验
//!
//! 传输是设备到设备的自签证书，没有公共 CA。文档 15 明确要求：
//! **不允许在 TLS 身份未核验时发送文件**、**不允许仅依赖 mDNS 名称判断身份**。
//! 因此客户端不「接受任意证书」，而是把服务端证书的 SHA-256 指纹与
//! 配对时记录的指纹做**常量时间比较** —— 指纹不符直接握手失败。
//!
//! 这里使用 rustls 的 `ServerCertVerifier` 自定义实现：
//! - `verify_server_cert`：只比对指纹（不校链、不校域名）；
//! - 握手签名校验交给 rustls 的 `verify_tls12_signature` / `verify_tls13_signature`
//!   （用 `CryptoProvider::signature_verification_algorithms`），保持真正的密码学签名验证。

use std::sync::Arc;

use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::crypto::{verify_tls12_signature, verify_tls13_signature, CryptoProvider};
use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer, ServerName, UnixTime};
use rustls::{ClientConfig, DigitallySignedStruct, Error as RustlsError, ServerConfig, SignatureScheme};

use crate::{Result, TransferError};

/// 服务端 TLS 配置：使用设备身份的自签证书与私钥。
pub fn server_config(identity: &crate::identity::Identity) -> Result<Arc<ServerConfig>> {
    let cert = CertificateDer::from(identity.cert_der.clone());
    let key = PrivateKeyDer::Pkcs8(
        PrivatePkcs8KeyDer::from(identity.key_pem.as_bytes().to_vec()),
    );
    // 上面的 key_pem 是 PEM 文本，rustls 需要 DER；这里改用 PEM 解析器。
    let _ = key;
    let key_der = pem_to_der(&identity.key_pem)?;
    let key = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(key_der));

    let config = ServerConfig::builder_with_provider(provider())
        .with_safe_default_protocol_versions()
        .map_err(|e| TransferError::Tls(format!("TLS 协议版本：{e}")))?
        .with_no_client_auth()
        .with_single_cert(vec![cert], key)
        .map_err(|e| TransferError::Tls(format!("TLS 服务端证书配置：{e}")))?;
    Ok(Arc::new(config))
}

/// 客户端 TLS 配置：只信任**指纹等于 [expected_fingerprint]** 的服务端证书。
pub fn client_config(expected_fingerprint: &str) -> Result<Arc<ClientConfig>> {
    let verifier = Arc::new(PinnedFingerprintVerifier {
        expected: expected_fingerprint.to_ascii_lowercase(),
        provider: provider(),
    });
    let config = ClientConfig::builder_with_provider(provider())
        .with_safe_default_protocol_versions()
        .map_err(|e| TransferError::Tls(format!("TLS 协议版本：{e}")))?
        .dangerous()
        .with_custom_certificate_verifier(verifier)
        .with_no_client_auth();
    Ok(Arc::new(config))
}

/// 仅安装一次 ring CryptoProvider；已安装时忽略错误。
pub fn ensure_crypto_provider() {
    let _ = rustls::crypto::ring::default_provider().install_default();
}

fn provider() -> Arc<CryptoProvider> {
    ensure_crypto_provider();
    Arc::new(rustls::crypto::ring::default_provider())
}

/// 把 PEM 块解成 DER（跳过 `-----BEGIN/END-----` 头尾并做 base64 解码）。
fn pem_to_der(pem: &str) -> Result<Vec<u8>> {
    let mut b64 = String::new();
    for line in pem.lines() {
        let line = line.trim();
        if line.starts_with("-----") || line.is_empty() {
            continue;
        }
        b64.push_str(line);
    }
    base64_decode(&b64).ok_or_else(|| TransferError::Tls("私钥 PEM 解码失败".into()))
}

fn base64_decode(s: &str) -> Option<Vec<u8>> {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = Vec::with_capacity(s.len() / 4 * 3);
    let mut buf = 0u32;
    let mut bits = 0u32;
    for c in s.bytes() {
        if c == b'=' {
            break;
        }
        let v = TABLE.iter().position(|&t| t == c)? as u32;
        buf = (buf << 6) | v;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((buf >> bits) as u8);
        }
    }
    Some(out)
}

/// 指纹钉扎的证书校验器。
#[derive(Debug)]
struct PinnedFingerprintVerifier {
    expected: String,
    provider: Arc<CryptoProvider>,
}

impl ServerCertVerifier for PinnedFingerprintVerifier {
    fn verify_server_cert(
        &self,
        end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        _server_name: &ServerName<'_>,
        _ocsp_response: &[u8],
        _now: UnixTime,
    ) -> std::result::Result<ServerCertVerified, RustlsError> {
        let actual = crate::identity::sha256_hex(end_entity.as_ref());
        if constant_time_eq(actual.as_bytes(), self.expected.as_bytes()) {
            Ok(ServerCertVerified::assertion())
        } else {
            Err(RustlsError::General(format!(
                "服务端证书指纹不匹配（期望 {}…，实际 {}…）",
                &self.expected[..self.expected.len().min(12)],
                &actual[..12]
            )))
        }
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> std::result::Result<HandshakeSignatureValid, RustlsError> {
        verify_tls12_signature(message, cert, dss, &self.provider.signature_verification_algorithms)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> std::result::Result<HandshakeSignatureValid, RustlsError> {
        verify_tls13_signature(message, cert, dss, &self.provider.signature_verification_algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.provider.signature_verification_algorithms.supported_schemes()
    }
}

/// 常量时间比较（避免指纹比较的时序侧信道）。
fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::identity::Identity;

    #[test]
    fn server_config_builds_from_identity() {
        let id = Identity::generate().unwrap();
        let cfg = server_config(&id).unwrap();
        // 只要配置构建成功即可（rustls 会校验证书与私钥匹配）
        assert!(format!("{cfg:?}").len() > 0);
    }

    #[test]
    fn client_config_builds_with_fingerprint() {
        let id = Identity::generate().unwrap();
        let cfg = client_config(&id.fingerprint).unwrap();
        assert!(!format!("{cfg:?}").is_empty());
    }

    #[test]
    fn pem_to_der_roundtrip() {
        let id = Identity::generate().unwrap();
        let der = pem_to_der(&id.key_pem).unwrap();
        assert!(!der.is_empty());
    }

    #[test]
    fn constant_time_eq_works() {
        assert!(constant_time_eq(b"abc", b"abc"));
        assert!(!constant_time_eq(b"abc", b"abd"));
        assert!(!constant_time_eq(b"abc", b"ab"));
    }
}
